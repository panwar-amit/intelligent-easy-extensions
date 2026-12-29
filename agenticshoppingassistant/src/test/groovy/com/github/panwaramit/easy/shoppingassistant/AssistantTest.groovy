package com.github.panwaramit.easy.shoppingassistant

import groovy.text.SimpleTemplateEngine
import groovy.json.JsonOutput
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import de.hybris.platform.apiregistryservices.model.ConsumedDestinationModel
import de.hybris.platform.apiregistryservices.services.DestinationService
import de.hybris.platform.basecommerce.model.site.BaseSiteModel
import de.hybris.platform.core.model.c2l.CurrencyModel
import de.hybris.platform.core.model.c2l.LanguageModel
import de.hybris.platform.servicelayer.config.ConfigurationService
import de.hybris.platform.servicelayer.i18n.CommonI18NService
import de.hybris.platform.site.BaseSiteService
import groovy.json.JsonSlurper
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes

import java.security.KeyStore
import java.security.Signature

import static org.mockito.Mockito.mock
import static org.mockito.Mockito.when

/** The services with a pretended agentic commerce server. Run with Gradle. */
class AssistantTest {

    private static final String EVENTS = 'event: text\ndata: {"text":"Grüße 📷"}\n\nevent: end\ndata: {}\n\n'

    @Rule
    public TemporaryFolder folder = new TemporaryFolder()

    private final Map<String, String> settings = [:]
    private final List<Map> asked = []
    private Closure answer = { HttpExchange x -> reply(x, 200, x.requestURI.path.endsWith('messages') ? EVENTS : '{"name":"Helper"}') }
    private HttpServer http
    private String url
    private boolean active
    private AssistantServer server

    @Before
    void start() {
        http = HttpServer.create(new InetSocketAddress('127.0.0.1', 0), 0)
        http.createContext('/') { HttpExchange x ->
            asked << [path: x.requestURI.path, headers: x.requestHeaders, body: x.requestBody.getText('UTF-8')]
            answer(x)
        }
        http.start()
        settings['agenticshoppingassistant.key'] = 'secret-key'
        url = "http://127.0.0.1:${http.address.port}/"
        active = true
        // Pretended, because real models need a running platform
        def destination = mock(ConsumedDestinationModel)
        when(destination.getUrl()).thenAnswer { url }
        when(destination.isActive()).thenAnswer { active }
        def destinations = [getDestinationByIdAndByDestinationTargetId: { String id, String target ->
            id == 'agentic-shopping-assistant-shop' && target == 'agentic-commerce' ? destination : null
        }] as DestinationService
        // Only getString is used, so the kind of the configuration does not matter
        def kind = ConfigurationService.getMethod('getConfiguration').returnType
        def configuration = [getString: { String name, String other = null -> settings.getOrDefault(name, other) }].asType(kind)
        server = new AssistantServer(
                destinationService: destinations,
                connection: new AssistantConnection(configurationService: [getConfiguration: { -> configuration }] as ConfigurationService))
    }

    @After
    void stop() {
        http.stop(0)
        RequestContextHolder.resetRequestAttributes()
    }

    private static void reply(HttpExchange x, int status, String text) {
        byte[] bytes = text.getBytes('UTF-8')
        x.sendResponseHeaders(status, bytes.length ?: -1)
        x.responseBody.withCloseable { it.write(bytes) }
    }

    private static BaseSiteService site(String uid) {
        def found = mock(BaseSiteModel)
        when(found.getUid()).thenReturn(uid)
        [getCurrentBaseSite: { -> found }] as BaseSiteService
    }

    private Map about(String uid = 'shop') {
        new AssistantAboutController(server: server, baseSiteService: site(uid)).execute([:])
    }

    /** What the controller returns, and what it wrote to the browser. */
    private Map say(Object body, boolean gone = false) {
        def written = new StringWriter()
        def out = new PrintWriter(written) {
            @Override
            boolean checkError() { gone }
        }
        def sent = [headers: [:], request: [:]]
        def response = [
                setStatus     : { int s -> sent.status = s },
                setContentType: { String t -> sent.type = t },
                setHeader     : { String n, String v -> sent.headers[n] = v },
                getWriter     : { -> out }
        ] as HttpServletResponse
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes([setAttribute: { String n, Object v -> sent.request[n] = v }] as HttpServletRequest, response))
        def language = mock(LanguageModel)
        when(language.getIsocode()).thenReturn('de')
        def currency = mock(CurrencyModel)
        when(currency.getIsocode()).thenReturn('EUR')
        def i18n = [getCurrentLanguage: { -> language }, getCurrentCurrency: { -> currency }] as CommonI18NService
        def result = new AssistantMessagesController(server: server, baseSiteService: site('shop'), commonI18NService: i18n)
                .execute([body: body, headers: [authorization: 'Bearer of-the-customer', cookie: 'a=b']])
        [result: result, written: written.toString(), sent: sent]
    }

    /** Another value there would replace the one in local.properties, and a secret would be public. */
    @Test
    void thePropertiesSetOnlyTheName() {
        Properties found = new Properties()
        getClass().getResourceAsStream('/easy.properties').withCloseable { found.load(it) }
        assert found.keySet() == ['agenticshoppingassistant.name'] as Set
        assert found['agenticshoppingassistant.name'].length() in 2..60
    }

    /** The framework reads the installer's form as a Groovy template. A mistake here breaks the list of all repositories. */
    @Test
    void theFormOfTheInstallerIsAGoodTemplate() {
        String form = JsonOutput.toJson(new JsonSlurper().parse(getClass().getResource('/easy-installer-wizard.json')))
        String shown = new SimpleTemplateEngine().createTemplate(form).make([:]).toString()
        assert new JsonSlurper().parseText(shown).configurationSchema.required == ['site', 'url']
        assert !form.contains('$') // it checks the answers without filling in its own lists, and refuses every one
    }

    @Test
    void theNameIsAskedOnceAndKept() {
        assert about() == [responseCode: 200, body: [name: 'Helper']]
        assert about().responseCode == 200
        assert asked*.path == ['/chat/v1']
        assert asked[0].headers.getFirst('Authorization') == 'Bearer secret-key'
    }

    @Test
    void theShopCanNameTheAssistant() {
        settings['agenticshoppingassistant.name'] = 'Mia'
        assert about().body == [name: 'Mia']
        say([message: 'Hi', name: 'From the browser'])
        assert new JsonSlurper().parseText(asked.last().body).name == 'Mia'
        settings['agenticshoppingassistant.name.shop'] = '  Mia \n from   Electronics '
        assert about().body == [name: 'Mia from Electronics']
        settings['agenticshoppingassistant.name.shop'] = 'x' * 80
        assert about().body.name.length() == 60 // the server refuses longer ones
        settings['agenticshoppingassistant.name.shop'] = 'x'
        assert about().body == [name: 'Helper']
    }

    @Test
    void aNameAloneMakesNoAssistant() {
        settings['agenticshoppingassistant.name'] = 'Mia'
        answer = { HttpExchange x -> reply(x, 401, '{}') }
        assert about().responseCode == 404
        assert about('other').responseCode == 404
    }

    @Test
    void aSiteWithoutDestinationHasNoAssistant() {
        assert about('other').responseCode == 404
        active = false
        assert about().responseCode == 404
        assert say([message: 'Hi']).result.responseCode == 404
        assert asked.empty
    }

    @Test
    void withoutKeyOrCertificateNobodyIsAsked() {
        settings.clear()
        assert about().responseCode == 404
        assert say([message: 'Hi']).result.responseCode == 404
        assert asked.empty
    }

    @Test
    void aServerThatFailsMeansNoAssistant() {
        for (int status in [401, 404, 500]) {
            answer = { HttpExchange x -> reply(x, status, '{}') }
            url += '/' // a new address, so nothing is kept
            assert about().responseCode == 404
        }
        assert asked.size() == 3
        http.stop(0)
        url += '/'
        assert about().responseCode == 404
    }

    @Test
    void theAnswerReachesTheBrowserUnchanged() {
        def r = say([message: 'Hallo', place: [sku: '1'], language: 'xx', customer: 'Ann'])
        assert r.written == EVENTS
        assert r.sent.type == 'text/event-stream;charset=UTF-8'
        assert r.sent.headers['Cache-Control'] == 'no-store'
        assert r.sent.request.any { name, value -> name.contains('ShallowEtagHeaderFilter') && value } // nothing is kept back
        assert r.result == [responseCode: 200, body: '']
        // Language and currency come from OCC, and unknown fields stay here
        assert new JsonSlurper().parseText(asked[0].body) == [message: 'Hallo', place: [sku: '1'], language: 'de', currency: 'EUR']
    }

    @Test
    void nothingAboutTheCustomerIsPassedOn() {
        say([message: 'Hi'])
        assert asked[0].headers.getFirst('Authorization') == 'Bearer secret-key'
        assert !asked[0].headers.containsKey('Cookie')
        assert !asked[0].headers.toString().contains('of-the-customer')
    }

    @Test
    void aCustomerWhoLeftEndsTheAnswer() {
        answer = { HttpExchange x ->
            x.sendResponseHeaders(200, 0)
            x.responseBody.write('event: text\n'.bytes)
            x.responseBody.flush()
            sleep(3000)
            x.close()
        }
        long start = System.currentTimeMillis()
        assert say([message: 'Hi'], true).written == 'event: text\n'
        assert System.currentTimeMillis() - start < 2500
    }

    @Test
    void onlyWordsForTheCustomerArePassedOn() {
        answer = { HttpExchange x -> reply(x, 400, '{"detail":"The message is too long"}') }
        assert say([message: 'Hi']).result == [responseCode: 400, body: [detail: 'The message is too long']]
        answer = { HttpExchange x -> reply(x, 401, '{"detail":"Only SAP Commerce"}') }
        assert say([message: 'Hi']).result == [responseCode: 503, body: [detail: 'The assistant is not available']]
        assert say('text').result.responseCode == 400
        assert say(null).result.responseCode == 400
    }

    @Test
    void redirectsAreNotFollowed() {
        answer = { HttpExchange x ->
            x.responseHeaders.add('Location', "http://127.0.0.1:${http.address.port}/elsewhere")
            reply(x, 302, '')
        }
        assert say([message: 'Hi']).result.responseCode == 503
        assert asked.size() == 1
    }

    @Test
    void theProofIsNeverSentWithoutEncryption() {
        url = 'http://assistant.example'
        assert about().responseCode == 404
        assert say([message: 'Hi']).result.responseCode == 503
    }

    @Test
    void aCertificateSignsALoginForThisAddress() {
        for (kind in [['RSA', '2048', 'SHA256withRSA', 'RS256'], ['EC', '256', 'SHA256withECDSAinP1363Format', 'ES256']]) {
            def store = keyStore(kind[0], kind[1])
            settings['agenticshoppingassistant.certificate.path'] = store.path
            settings['agenticshoppingassistant.certificate.password'] = 'changeit'
            asked.clear()
            url += '/'
            assert about().responseCode == 200
            def parts = (asked[0].headers.getFirst('Authorization') - 'Bearer ').split('\\.')
            def decoded = parts[0..1].collect { new JsonSlurper().parse(Base64.urlDecoder.decode(it)) }
            assert decoded[0].alg == kind[3]
            assert decoded[1].aud == "http://127.0.0.1:${http.address.port}/chat/v1".toString()
            assert decoded[1].exp - decoded[1].iat == 60
            def check = Signature.getInstance(kind[2])
            check.initVerify(KeyStore.getInstance(store, 'changeit'.toCharArray()).getCertificate('shop'))
            check.update("${parts[0]}.${parts[1]}".toString().bytes)
            assert check.verify(Base64.urlDecoder.decode(parts[2]))
        }
    }

    @Test
    void aRelativePathIsInTheSecurityFolder() {
        def store = keyStore('EC', '256')
        new File(folder.newFolder('security'), 'mine.p12').bytes = store.bytes
        settings['HYBRIS_CONFIG_DIR'] = folder.root.path
        settings['agenticshoppingassistant.certificate.path'] = 'mine.p12'
        settings['agenticshoppingassistant.certificate.password'] = 'changeit'
        assert about().responseCode == 200
        assert asked[0].headers.getFirst('Authorization').count('.') == 2
    }

    @Test
    void aMissingCertificateDoesNotFallBackToTheKey() {
        settings['agenticshoppingassistant.certificate.path'] = '/does/not/exist.p12'
        assert about().responseCode == 404
        assert say([message: 'Hi']).result.responseCode == 503
        assert asked.empty
    }

    private File keyStore(String kind, String size) {
        def file = new File(folder.root, "${kind}.p12")
        def command = [System.getProperty('java.home') + '/bin/keytool', '-genkeypair', '-alias', 'shop', '-keyalg', kind, '-dname', 'CN=shop',
                       '-validity', '30', '-storetype', 'PKCS12', '-keystore', file.path, '-storepass', 'changeit']
        command += kind == 'EC' ? ['-groupname', 'secp256r1'] : ['-keysize', size]
        def run = command*.toString().execute()
        run.waitFor()
        assert run.exitValue() == 0
        file
    }
}
