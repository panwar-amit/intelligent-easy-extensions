package com.github.panwaramit.easy.whatsapp

import com.github.panwaramit.easy.whatsapp.models.AgenticWhatsAppConversationModel
import com.github.panwaramit.easy.whatsapp.models.AgenticWhatsAppMessageModel
import de.hybris.platform.core.PK
import de.hybris.platform.servicelayer.exceptions.ModelSavingException
import de.hybris.platform.servicelayer.model.ModelService
import de.hybris.platform.servicelayer.search.FlexibleSearchQuery
import de.hybris.platform.servicelayer.search.FlexibleSearchService
import de.hybris.platform.task.TaskModel
import de.hybris.platform.task.TaskService
import de.hybris.platform.tx.Transaction
import de.hybris.platform.tx.TransactionBody
import de.hybris.platform.util.Config
import de.hybris.platform.util.Utilities
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import groovy.transform.CompileStatic
import jakarta.annotation.Resource
import org.springframework.jdbc.core.JdbcTemplate

/**
 * Keeps messages until they are answered, and one conversation for each customer.
 * All nodes of a cluster use it, so the database decides: a message is saved once, and one node answers a customer at a time.
 */
@CompileStatic
class ConversationStore {

    static final String RUNNER = 'agenticWhatsAppAnswerTask'
    private static final long LATER = 15_000L
    private static final long HOUR = 3_600_000L

    @Resource
    ModelService modelService

    @Resource
    FlexibleSearchService flexibleSearchService

    @Resource
    TaskService taskService

    @Resource
    JdbcTemplate jdbcTemplate

    @Resource(name = 'agenticWhatsAppSettings')
    WhatsAppSettings settings

    /**
     * Saves a message, and a task that looks later whether it was answered. Returns the conversation that needs an answer,
     * or null if Meta delivered the message before or this customer wrote too much.
     */
    Long receive(String site, Incoming message) {
        String reference = settings.hidden(message.id)
        String customer = settings.hidden("${site} ${message.person}".toString())
        if (exists(reference)) {
            return null
        }
        boolean answered = countSince(customer, new Date(System.currentTimeMillis() - HOUR)) < settings.messagesPerHour
        AgenticWhatsAppConversationModel conversation = conversation(site, customer)
        try {
            inTransaction {
                AgenticWhatsAppMessageModel model = modelService.<AgenticWhatsAppMessageModel> create(AgenticWhatsAppMessageModel)
                model.reference = reference
                model.customer = customer
                model.receivedAt = new Date()
                model.waiting = answered
                model.content = answered ? JsonOutput.toJson([id: message.id, userId: message.userId, phone: message.phone, text: message.text]) : null
                modelService.save(model)
                if (answered) {
                    TaskModel task = modelService.<TaskModel> create(TaskModel)
                    task.runnerBean = RUNNER
                    task.executionDate = new Date(System.currentTimeMillis() + LATER)
                    task.context = conversation.pk.longValue
                    taskService.scheduleTask(task)
                }
                return null
            }
        } catch (ModelSavingException e) {
            if (!exists(reference)) { // otherwise another node saved it in the same moment
                throw e
            }
            return null
        }
        return answered ? (Long) conversation.pk.longValue : null
    }

    /** Takes the customer for this time, or returns null if somebody else answers now. */
    String claim(long conversation, long millis) {
        String token = UUID.randomUUID().toString()
        long now = System.currentTimeMillis()
        int rows = jdbcTemplate.update("UPDATE ${table()} SET p_busyuntil = ?, p_busytoken = ? WHERE PK = ? AND (p_busyuntil IS NULL OR p_busyuntil < ?)".toString(),
                now + millis, token, conversation, now)
        return rows == 1 ? token : null
    }

    /** Keeps the customer for more time. False if somebody else took over. */
    boolean renew(long conversation, String token, long millis) {
        return jdbcTemplate.update("UPDATE ${table()} SET p_busyuntil = ? WHERE PK = ? AND p_busytoken = ?".toString(),
                System.currentTimeMillis() + millis, conversation, token) == 1
    }

    /** Lets others answer again. */
    void release(long conversation, String token) {
        jdbcTemplate.update("UPDATE ${table()} SET p_busyuntil = NULL, p_busytoken = NULL WHERE PK = ? AND p_busytoken = ?".toString(), conversation, token)
        Utilities.invalidateCache(PK.fromLong(conversation))
    }

    /** The conversation as it is in the database now, or null if it was deleted. */
    AgenticWhatsAppConversationModel load(long conversation) {
        PK pk = PK.fromLong(conversation)
        Utilities.invalidateCache(pk)
        List<AgenticWhatsAppConversationModel> found = find('SELECT {pk} FROM {AgenticWhatsAppConversation} WHERE {pk}=?v', pk)
        if (found.isEmpty()) {
            return null
        }
        modelService.refresh(found[0])
        return found[0]
    }

    /**
     * All that the customer wrote and nobody answered. What is taken is deleted at once and is never taken again:
     * a customer can send a message twice, but must not get products into the cart twice.
     */
    List<Incoming> take(AgenticWhatsAppConversationModel conversation) {
        return inTransaction {
            List<AgenticWhatsAppMessageModel> found = find(
                    'SELECT {pk} FROM {AgenticWhatsAppMessage} WHERE {customer}=?v AND {waiting}=1 ORDER BY {receivedAt}, {pk}', conversation.customer)
            List<Incoming> taken = found.collect { AgenticWhatsAppMessageModel m ->
                modelService.refresh(m)
                Map saved = (Map) new JsonSlurper().parseText(m.content)
                m.content = null
                m.waiting = false
                return new Incoming(id: saved.id as String, userId: saved.userId as String, phone: saved.phone as String, text: saved.text as String)
            }
            modelService.saveAll(found)
            return taken
        }
    }

    /** Saves a task that tells the customer when the order is placed. It holds the phone number until then, at most as long as OrderTask waits. */
    void watch(String site, Incoming to, String watch) {
        TaskModel task = modelService.<TaskModel> create(TaskModel)
        task.runnerBean = OrderTask.RUNNER
        task.executionDate = new Date(System.currentTimeMillis() + OrderTask.SOON)
        task.context = JsonOutput.toJson([site: site, phone: to.phone, userId: to.userId, watch: watch, since: System.currentTimeMillis()])
        taskService.scheduleTask(task)
    }

    /** True for the first who asks about this order. A customer can have several links to one order, and must hear of it once. */
    boolean firstToTell(String site, String order) {
        String reference = settings.hidden("order ${site} ${order}".toString())
        if (exists(reference)) {
            return false
        }
        AgenticWhatsAppMessageModel told = modelService.<AgenticWhatsAppMessageModel> create(AgenticWhatsAppMessageModel)
        told.reference = reference
        told.customer = reference // nobody's, so it does not count as a message of the customer
        told.receivedAt = new Date()
        told.waiting = false
        modelService.save(told)
        return true
    }

    void remember(AgenticWhatsAppConversationModel conversation, String sealed) {
        conversation.sealedText = sealed
        conversation.lastMessageAt = new Date()
        modelService.save(conversation)
    }

    private AgenticWhatsAppConversationModel conversation(String site, String customer) {
        AgenticWhatsAppConversationModel known = byCustomer(customer)
        if (known == null) {
            known = modelService.<AgenticWhatsAppConversationModel> create(AgenticWhatsAppConversationModel)
            known.customer = customer
            known.site = site
            known.lastMessageAt = new Date()
            try {
                modelService.save(known)
            } catch (ModelSavingException e) {
                known = byCustomer(customer) // another node was faster
                if (known == null) {
                    throw e
                }
            }
        }
        return known
    }

    private AgenticWhatsAppConversationModel byCustomer(String customer) {
        List<AgenticWhatsAppConversationModel> found = find('SELECT {pk} FROM {AgenticWhatsAppConversation} WHERE {customer}=?v', customer)
        return found.isEmpty() ? null : found[0]
    }

    private boolean exists(String reference) {
        return !find('SELECT {pk} FROM {AgenticWhatsAppMessage} WHERE {reference}=?v', reference).isEmpty()
    }

    private int countSince(String customer, Date since) {
        FlexibleSearchQuery query = query('SELECT COUNT({pk}) FROM {AgenticWhatsAppMessage} WHERE {customer}=?v AND {receivedAt}>?since', customer)
        query.addQueryParameter('since', since)
        query.resultClassList = [Integer] as List<Class<?>>
        return flexibleSearchService.<Integer> search(query).result[0]
    }

    private <T> List<T> find(String text, Object value) {
        return flexibleSearchService.<T> search(query(text, value)).result
    }

    private static FlexibleSearchQuery query(String text, Object value) {
        FlexibleSearchQuery query = new FlexibleSearchQuery(text, [v: value] as Map<String, Object>)
        query.disableCaching = true
        query.disableSearchRestrictions = true
        return query
    }

    private static String table() {
        return Config.getString('db.tableprefix', '') + 'agenticwaconversations'
    }

    private static <T> T inTransaction(Closure<T> work) {
        return (T) Transaction.current().execute(new TransactionBody() {
            @Override
            Object execute() {
                return work.call()
            }
        })
    }
}
