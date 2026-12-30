package com.github.panwaramit.easy.whatsapp

import com.github.panwaramit.easy.shoppingassistant.AssistantConnection
import com.github.panwaramit.easy.shoppingassistant.AssistantServer
import com.github.panwaramit.easy.whatsapp.models.AgenticWhatsAppConversationModel
import com.github.panwaramit.easy.whatsapp.web.ReceiveController
import com.github.panwaramit.easy.whatsapp.web.VerifyController
import com.sap.cx.boosters.easy.core.configuration.service.EasyConfigurationService
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import de.hybris.platform.apiregistryservices.model.ConsumedDestinationModel
import de.hybris.platform.apiregistryservices.services.DestinationService
import de.hybris.platform.servicelayer.config.ConfigurationService
import de.hybris.platform.task.RetryLaterException
import de.hybris.platform.task.TaskModel
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.junit.After
import org.junit.Before
import org.junit.Test

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

import static org.mockito.Mockito.mock
import static org.mockito.Mockito.when

/** The extension with a pretended Meta and a pretended agentic commerce server. The database is tested in a running shop. Run with Gradle. */
class WhatsAppTest {

    private final Map<String, String> settings = [
            'agenticwhatsapp.appSecret'  : 'app-secret', 'agenticwhatsapp.verifyToken': 'verify-me',
            'agenticwhatsapp.accessToken': 'access', 'agenticshoppingassistant.key': 'key']
    private final List<Map> asked = []
    private final List<Map> sent = []
    private final List<Incoming> received = []
    private final List<String> remembered = []
    private final List<Long> started = []
    private final List<List> watched = []
    private final Set<String> told = []
    private List<Closure> answers = []
    private HttpServer http
    private WhatsAppSettings own
    private VerifyController verify
    private ReceiveController receive
    private AnswerWriter writer
    private OrderTask orders

    @Before
    void start() {
        http = HttpServer.create(new InetSocketAddress('127.0.0.1', 0), 0)
        http.createContext('/') { HttpExchange x ->
            Map body = (Map) new JsonSlurper().parseText(x.requestBody.getText('UTF-8'))
            if (x.requestURI.path == '/v27.0/12345/messages') {
                sent << body + [token: x.requestHeaders.getFirst('Authorization')]
                reply(x, 200, '{}')
            } else {
                asked << body
                answers.remove(0).call(x)
            }
        }
        http.start()
        String base = "http://127.0.0.1:${http.address.port}"
        ConsumedDestinationModel meta = destination('agentic-whatsapp-shop', base + '/v27.0/12345')
        ConsumedDestinationModel assistant = destination('agentic-shopping-assistant-shop', base)
        def destinations = [
                getDestinationByIdAndByDestinationTargetId: { String id, String target -> [meta, assistant].find { it.id == id } },
                getDestinationsByDestinationTargetId      : { String target -> [meta] }] as DestinationService
        def kind = ConfigurationService.getMethod('getConfiguration').returnType
        def configuration = [getString: { String name, String other = null -> settings.getOrDefault(name, other) }].asType(kind)
        def configurations = [getConfiguration: { -> configuration }] as ConfigurationService
        own = new WhatsAppSettings(configurationService: configurations, destinationService: destinations)
        ConversationStore store = new ConversationStore() {
            @Override
            Long receive(String site, Incoming message) {
                received << message
                return message.text in ['one', 'two'] ? 7L : null
            }

            @Override
            void remember(AgenticWhatsAppConversationModel conversation, String sealed) {
                remembered << sealed
            }

            @Override
            void watch(String site, Incoming to, String watch) {
                watched << [site, to.phone, watch]
            }

            @Override
            boolean firstToTell(String site, String order) {
                return told.add(order)
            }
        }
        verify = new VerifyController(settings: own)
        receive = new ReceiveController(settings: own, store: store, answering: new Answering() {
            @Override
            void soon(long conversation) {
                started << conversation
            }
        })
        AssistantServer server = new AssistantServer(destinationService: destinations,
                easyConfigurationService: [getConfiguration: { -> [:] }] as EasyConfigurationService,
                connection: new AssistantConnection(configurationService: configurations))
        writer = new AnswerWriter(server: server, meta: new MetaClient(settings: own), store: store, settings: own)
        orders = new OrderTask(server: server, meta: new MetaClient(settings: own), store: store, settings: own)
    }

    @After
    void stop() {
        http.stop(0)
    }

    // --- what Meta sends

    @Test
    void metaCanCheckTheAddressOnlyWithTheRightSecret() {
        def ask = { Map more -> verify.execute([parameters: ['hub.mode': 'subscribe', 'hub.challenge': '1158201444', 'hub.verify_token': 'verify-me'] + more]) }

        assert ask([:]) == [responseCode: 200, body: '1158201444']
        assert ask(['hub.verify_token': 'wrong']).responseCode == 403
        assert ask(['hub.verify_token': null]).responseCode == 403
        assert ask(['hub.mode': 'other']).responseCode == 403
        assert ask(['hub.challenge': '<script>alert(1)</script>']).responseCode == 403
    }

    @Test
    void onlyMessagesWithTheRightSignatureAreTaken() {
        String body = delivery([text('Hi ä')])

        assert receive.execute([body: body, headers: ['X-Hub-Signature-256': sign(body)]]).responseCode == 200
        assert received*.text == ['Hi ä']
        assert receive.execute([body: body + ' ', headers: ['X-Hub-Signature-256': sign(body)]]).responseCode == 403
        assert receive.execute([body: body, headers: ['X-Hub-Signature-256': sign(body, 'other')]]).responseCode == 403
        assert receive.execute([body: body, headers: [:]]).responseCode == 403
        assert receive.execute([body: null, headers: null]).responseCode == 403
        assert received.size() == 1
    }

    @Test
    void withoutAllSecretsNothingIsOpen() {
        ['appSecret', 'verifyToken', 'accessToken'].each { String name ->
            String before = settings.remove('agenticwhatsapp.' + name)
            String body = delivery([text('Hi')])
            assert receive.execute([body: body, headers: ['x-hub-signature-256': sign(body)]]).responseCode == 403
            assert verify.execute([parameters: ['hub.mode': 'subscribe', 'hub.challenge': '1', 'hub.verify_token': '']]).responseCode == 403
            settings['agenticwhatsapp.' + name] = before
        }
        assert received.isEmpty()
    }

    @Test
    void onlyNewMessagesOfPeopleToOurNumberCount() {
        take(delivery([text('one'), text('two'), text('old', [timestamp: '1700000000']), text('group', [group_id: 'g']), [id: 'r', type: 'reaction', from: '49', timestamp: now()],
                       [id: 'p', type: 'image', from: '49', timestamp: now()], text('hidden', [from: null, from_user_id: 'DE.1'])]))
        take(delivery([text('other number')], '999'))
        take('{"entry":[{"changes":[{"value":{"metadata":{"phone_number_id":"12345"},"statuses":[{"status":"read"}]}}]}]}')
        take('{"entry":"nothing"}')
        take('[]')
        take('{broken')

        assert received*.text == ['one', 'two', null, 'hidden']
        assert started == [7L]: 'messages that came together get one answer'
        assert received[3].person == 'DE.1' && received[3].phone == null
    }

    // --- what the customer gets

    @Test
    void theAnswerWithProductsAndTheConversation() {
        settings['agenticwhatsapp.pictures'] = '2'
        answers << events([['products', [products: [[sku: '1', name: 'Camera', price: '99.00 USD', imageUrl: 'https://shop.example/c.jpg'], [sku: '2', name: 'Lens', imageUrl: 'http://localhost/l.jpg']]]],
                           ['text', [text: 'Take the **Cam']], ['text', [text: 'era**. Größe M 📷']], ['end', [conversation: 'sealed-1']]])

        writer.answer(conversation(null), [message('A camera'), message('under 100')])

        assert asked == [[message: 'A camera\nunder 100', messenger: 'whatsapp']]
        assert remembered == ['sealed-1']
        assert sent*.token.unique() == ['Bearer access']
        assert sent[0].status == 'read' && sent[0].typing_indicator == [type: 'text']
        assert sent[1].image == [link: 'https://shop.example/c.jpg', caption: 'Camera\n99.00 USD'] && sent[1].to == '49'
        assert sent[2].text.body == 'Hello! I am the AI assistant of this shop.\n\nTake the *Camera*. Größe M 📷'
        assert sent.size() == 3
    }

    @Test
    void theLinkIsAButton() {
        answers << events([['link', [url: 'https://shop.example/approve/1', total: '20.00 USD']], ['text', [text: 'Please check it.']], ['end', [conversation: 'c']]])

        writer.answer(conversation('before'), [message('Yes')])

        assert asked[0].conversation == 'before'
        assert sent[1].interactive.body.text == 'Please check it.'
        assert sent[1].interactive.action.parameters == [display_text: 'Check and pay', url: 'https://shop.example/approve/1']
        assert sent.size() == 2
    }

    @Test
    void afterTheLinkTheOrderIsWatched() {
        answers << events([['link', [url: 'https://shop.example/approve/1', total: '20.00 USD', watch: 'w-1']], ['text', [text: 'Please check it.']], ['end', [conversation: 'c']]])
        writer.answer(conversation('before'), [message('Yes')])
        assert watched == [['shop', '49', 'w-1']]
    }

    @Test
    void theCustomerHearsOfThePlacedOrderOnceAndWithoutAsking() {
        answers << { HttpExchange x -> reply(x, 200, '{"state":"waiting"}') }
        assert waits(order()) == 15_000L: 'not paid yet'
        answers << { HttpExchange x -> reply(x, 503, '{}') }
        assert waits(order(60)) == 300_000L: 'no answer is no "no"'
        assert sent.isEmpty()

        2.times { // two links to the same order
            answers << { HttpExchange x -> reply(x, 200, '{"state":"placed","order":"4711","total":"20.00 USD"}') }
            orders.run(null, order())
        }
        assert asked.last() == [messenger: 'whatsapp', watch: 'w-1']
        assert sent.size() == 1 && sent[0].to == '49'
        assert sent[0].text.body == 'Thank you! Your order 4711 is placed. Total: 20.00 USD.'
    }

    @Test
    void anOrderThatIsClosedOrTooOldIsNotWatchedAnyMore() {
        answers << { HttpExchange x -> reply(x, 200, '{"state":"closed"}') }
        orders.run(null, order())
        answers << { HttpExchange x -> reply(x, 400, '{}') }
        orders.run(null, order())
        orders.run(null, order(23 * 60 + 1)) // asks nobody, because Meta would not take the message
        assert sent.isEmpty() && asked.size() == 2
    }

    @Test
    void aPersonWithoutPhoneNumberGetsAnAnswer() {
        answers << events([['text', [text: 'Hi.']], ['end', [conversation: 'c']]])
        writer.answer(conversation('x'), [new Incoming(id: 'm', userId: 'DE.1', text: 'Hi')])

        assert sent[1].recipient == 'DE.1' && !sent[1].containsKey('to')
    }

    @Test
    void anOldConversationStartsAgain() {
        answers << { HttpExchange x -> reply(x, 400, '{"detail":"ended"}') }
        answers << events([['text', [text: 'Hi.']], ['end', [conversation: 'new']]])

        writer.answer(conversation('too old'), [message('Hi')])

        assert asked*.conversation == ['too old', null] && remembered == ['new']
        assert sent[1].text.body.startsWith('Hello!')
    }

    @Test
    void theCustomerIsToldWhenItDoesNotWork() {
        answers << { HttpExchange x -> reply(x, 503, '{}') }
        writer.answer(conversation('x'), [message('Hi')])
        assert sent.last().text.body.startsWith('I cannot answer')

        answers << events([['text', [text: 'It is in your ca']]]) // breaks off
        writer.answer(conversation('x'), [message('Hi')])
        assert sent.last().text.body.startsWith('Something went wrong')
        assert remembered.isEmpty()

        writer.answer(conversation('x'), [new Incoming(id: 'm', phone: '49')])
        assert sent.last().text.body.startsWith('I can only read text')
        writer.answer(conversation('x'), [message('x' * 1001)])
        assert sent.last().text.body.startsWith('This message is too long')
        assert asked.size() == 2
    }

    @Test
    void aLongAnswerIsSentInPiecesWithoutLosingAWord() {
        String text = (1..1500).join(' ')
        answers << events([['text', [text: text]], ['end', [conversation: 'c']]])
        writer.answer(conversation('x'), [message('Count')])

        List<String> parts = sent.drop(1)*.text*.body
        assert parts.size() == 2 && parts.every { it.length() <= 4096 } && parts.join(' ') == text
    }

    @Test
    void hiddenNamesDoNotTellThePhoneNumber() {
        assert own.hidden('4917') == own.hidden('4917') && own.hidden('4917') != own.hidden('4918')
        assert !own.hidden('4917').contains('4917')
    }

    // --- helpers

    private static TaskModel order(int minutes = 0) {
        TaskModel task = new TaskModel()
        task.context = JsonOutput.toJson([site: 'shop', phone: '49', userId: 'DE.1', watch: 'w-1', since: System.currentTimeMillis() - minutes * 60_000L])
        return task
    }

    private Long waits(TaskModel task) {
        try {
            orders.run(null, task)
            return null
        } catch (RetryLaterException e) {
            return e.delay
        }
    }

    private void take(String body) {
        assert receive.execute([body: body, headers: ['x-hub-signature-256': sign(body)]]).responseCode == 200
    }

    private static String now() {
        return String.valueOf(System.currentTimeMillis().intdiv(1000))
    }

    private static Map text(String text, Map more = [:]) {
        return [id: 'wamid.' + text, type: 'text', from: '49', timestamp: now(), text: [body: text]] + more
    }

    private static String delivery(List<Map> messages, String number = '12345') {
        return JsonOutput.toJson([object: 'whatsapp_business_account', entry: [[id: '1', changes: [[field: 'messages', value: [metadata: [phone_number_id: number], messages: messages]]]]]])
    }

    private static String sign(String body, String secret = 'app-secret') {
        Mac mac = Mac.getInstance('HmacSHA256')
        mac.init(new SecretKeySpec(secret.bytes, 'HmacSHA256'))
        return 'sha256=' + mac.doFinal(body.getBytes('UTF-8')).encodeHex()
    }

    private static Incoming message(String text) {
        return new Incoming(id: 'wamid.1', phone: '49', userId: 'DE.1', text: text)
    }

    private static AgenticWhatsAppConversationModel conversation(String sealed) {
        AgenticWhatsAppConversationModel model = new AgenticWhatsAppConversationModel()
        model.site = 'shop'
        model.sealedText = sealed
        return model
    }

    private static ConsumedDestinationModel destination(String id, String url) {
        ConsumedDestinationModel found = mock(ConsumedDestinationModel)
        when(found.getId()).thenReturn(id)
        when(found.getUrl()).thenReturn(url)
        when(found.isActive()).thenReturn(true)
        return found
    }

    private static Closure events(List<List> events) {
        String text = events.collect { "event: ${it[0]}\ndata: ${JsonOutput.toJson(it[1])}\n\n" }.join('')
        return { HttpExchange x -> reply(x, 200, text) }
    }

    private static void reply(HttpExchange x, int status, String text) {
        byte[] bytes = text.getBytes('UTF-8')
        x.sendResponseHeaders(status, bytes.length)
        x.responseBody.withCloseable { it.write(bytes) }
    }
}
