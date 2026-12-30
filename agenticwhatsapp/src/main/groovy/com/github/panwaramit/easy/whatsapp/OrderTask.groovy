package com.github.panwaramit.easy.whatsapp

import com.github.panwaramit.easy.shoppingassistant.AssistantServer
import de.hybris.platform.servicelayer.exceptions.ModelSavingException
import de.hybris.platform.task.RetryLaterException
import de.hybris.platform.task.TaskModel
import de.hybris.platform.task.TaskRunner
import de.hybris.platform.task.TaskService
import groovy.json.JsonSlurper
import groovy.transform.CompileStatic
import jakarta.annotation.Resource
import org.slf4j.Logger
import org.slf4j.LoggerFactory

/**
 * Tells the customer that the order is placed, without being asked. The customer pays on the shop's page, so nothing in the chat says that it worked.
 * It asks the server again and again until the order is placed or closed. The text is the shop's own: no language model may say this by mistake.
 */
@CompileStatic
class OrderTask implements TaskRunner<TaskModel> {

    static final String RUNNER = 'agenticWhatsAppOrderTask'
    static final long SOON = 15_000L
    private static final long LATER = 300_000L
    /** Most people pay at once. */
    private static final long AT_ONCE = 30 * 60_000L
    /** 24 hours after the customer's last message, Meta takes only templates. */
    private static final long LONGEST = 23 * 3_600_000L
    private static final Logger LOG = LoggerFactory.getLogger(OrderTask)

    @Resource(name = 'agenticShoppingAssistantServer')
    AssistantServer server

    @Resource(name = 'agenticWhatsAppMetaClient')
    MetaClient meta

    @Resource(name = 'agenticWhatsAppConversationStore')
    ConversationStore store

    @Resource(name = 'agenticWhatsAppSettings')
    WhatsAppSettings settings

    @Override
    void run(TaskService tasks, TaskModel task) throws RetryLaterException {
        Map about = (Map) new JsonSlurper().parseText(task.context as String)
        String site = about.site as String
        long age = System.currentTimeMillis() - (about.since as Long)
        if (age > LONGEST) {
            return
        }
        Map<String, Object> order = server.order(site, [messenger: 'whatsapp', watch: about.watch] as Map<String, Object>)
        if (order?.state == 'closed') {
            return
        }
        if (order?.state != 'placed') {
            throw later(age < AT_ONCE ? SOON : LATER)
        }
        try {
            // Saved before the message goes out: rather no message than the same one twice
            if (!store.firstToTell(site, order.order as String)) {
                return
            }
        } catch (ModelSavingException ignored) { // another node says it in this moment
            throw later(SOON)
        }
        String text = settings.text('ordered').replace('{order}', order.order as String).replace('{total}', (order.total ?: '') as String)
        meta.text(site, new Incoming(phone: about.phone as String, userId: about.userId as String), text)
    }

    @Override
    void handleError(TaskService tasks, TaskModel task, Throwable error) {
        LOG.error('A customer in WhatsApp was not told about an order: {}', error.class.simpleName)
    }

    private static RetryLaterException later(long delay) {
        RetryLaterException later = new RetryLaterException('The order is not placed yet')
        later.delay = delay
        later.method = RetryLaterException.Method.LINEAR
        return later
    }
}
