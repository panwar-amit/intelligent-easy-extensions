package com.github.panwaramit.easy.shoppingassistant

import com.sap.cx.boosters.easy.core.configuration.service.EasyConfigurationService
import de.hybris.platform.apiregistryservices.model.ConsumedDestinationModel
import de.hybris.platform.apiregistryservices.services.DestinationService
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import groovy.transform.CompileStatic
import jakarta.annotation.Resource
import org.slf4j.Logger
import org.slf4j.LoggerFactory

import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap

/**
 * The agentic commerce server, as the API registry describes it. Each base site has its own destination,
 * because each shop has its own address there. A site without an active destination has no assistant.
 */
@CompileStatic
class AssistantServer {

    static final String TARGET = 'agentic-commerce'
    /** The framework joins the answers of all extensions, so the word must be ours alone. */
    static final String NAME = 'assistantName'
    static final String DESTINATION = 'agentic-shopping-assistant-'

    private static final Logger LOG = LoggerFactory.getLogger(AssistantServer)
    private static final String PATH = '/chat/v1'
    private static final int WAIT = 120_000
    private static final int WAIT_ABOUT = 5_000
    private static final long KEEP_NAME = 60_000
    private static final long KEEP_NOTHING = 10_000
    private static final Set<String> HERE = ['localhost', '127.0.0.1', '[::1]'] as Set<String>

    @Resource
    DestinationService destinationService

    @Resource(name = 'agenticShoppingAssistantConnection')
    AssistantConnection connection

    @Resource
    EasyConfigurationService easyConfigurationService

    private final Map<String, Known> names = new ConcurrentHashMap<>()

    /** The assistant's name, or null if this site has none or the server does not answer. Every page asks, so the answer is kept for a moment. */
    String name(String site) {
        ConsumedDestinationModel destination = destination(site)
        if (destination == null) {
            return null
        }
        String key = "${site} ${destination.url}"
        Known known = names.get(key)
        if (known == null || known.until < System.currentTimeMillis()) {
            String name = ask(site, destination)
            name = name ? ownName() ?: name : null
            known = new Known(name, System.currentTimeMillis() + (name ? KEEP_NAME : KEEP_NOTHING))
            names.put(key, known)
        }
        return known.name
    }

    /** Sends a message. The answer is a stream that must be closed. Null if this site has no assistant. */
    HttpResponse<InputStream> send(String site, Map<String, Object> message) {
        ConsumedDestinationModel destination = destination(site)
        if (destination == null) {
            return null
        }
        String name = ownName()
        Map<String, Object> body = name ? message + ([name: name] as Map<String, Object>) : message
        HttpRequest request = request(destination, PATH + '/messages', destination.maxResponseTimeout ?: WAIT)
                .header('Content-Type', 'application/json')
                .header('Accept', 'text/event-stream')
                .POST(HttpRequest.BodyPublishers.ofString(JsonOutput.toJson(body)))
                .build()
        HttpResponse<InputStream> answer = connection.client.send(request, HttpResponse.BodyHandlers.ofInputStream())
        warnIfRefused(site, answer.statusCode())
        return answer
    }

    /** Asks about the order behind a link to pay: "state" is waiting, closed or placed, then with "order" and "total". Null if there is no answer now. */
    Map<String, Object> order(String site, Map<String, Object> question) {
        ConsumedDestinationModel destination = destination(site)
        if (destination == null) {
            return null
        }
        try {
            HttpRequest request = request(destination, PATH + '/order', WAIT_ABOUT)
                    .header('Content-Type', 'application/json')
                    .POST(HttpRequest.BodyPublishers.ofString(JsonOutput.toJson(question)))
                    .build()
            HttpResponse<String> answer = connection.client.send(request, HttpResponse.BodyHandlers.ofString())
            if (answer.statusCode() == 200) {
                return (Map<String, Object>) new JsonSlurper().parseText(answer.body())
            }
            warnIfRefused(site, answer.statusCode())
            // The server does not know this order and never will
            return answer.statusCode() in [400, 404] ? [state: 'closed'] as Map<String, Object> : null
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt()
        } catch (Exception e) {
            LOG.warn('The agentic commerce server does not say whether an order of site {} was placed: {}', site, e.class.simpleName)
        }
        return null
    }

    /** The name from the installer's form, or null. In a form that the server accepts, which refuses names that are too long or too short. */
    private String ownName() {
        String name = (easyConfigurationService.configuration?.get(NAME) ?: '').toString().replaceAll(/[\s\p{Cntrl}]+/, ' ').trim()
        return name.length() < 2 ? null : name.take(60).trim()
    }

    private String ask(String site, ConsumedDestinationModel destination) {
        try {
            HttpRequest request = request(destination, PATH, WAIT_ABOUT).GET().build()
            HttpResponse<String> answer = connection.client.send(request, HttpResponse.BodyHandlers.ofString())
            if (answer.statusCode() == 200) {
                return ((Map) new JsonSlurper().parseText(answer.body())).get('name') as String
            }
            warnIfRefused(site, answer.statusCode())
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt()
        } catch (Exception e) {
            LOG.warn('The shopping assistant of site {} is not available: {}', site, e.toString())
        }
        return null
    }

    private HttpRequest.Builder request(ConsumedDestinationModel destination, String path, int wait) {
        String base = destination.url.replaceAll('/+$', '')
        URI address = URI.create(base + path)
        if (address.scheme != 'https' && !(address.host in HERE || address.host?.endsWith('.localhost'))) {
            throw new IllegalStateException("The destination ${destination.id} must use https")
        }
        return HttpRequest.newBuilder(address)
                .timeout(Duration.ofMillis(wait))
                .header('Authorization', connection.authorization(base + PATH))
    }

    private ConsumedDestinationModel destination(String site) {
        if (!site || !connection.configured) {
            return null
        }
        def found = destinationService.getDestinationByIdAndByDestinationTargetId(DESTINATION + site, TARGET)
        return found instanceof ConsumedDestinationModel && found.active ? (ConsumedDestinationModel) found : null
    }

    private static void warnIfRefused(String site, int status) {
        if (status == 401 || status == 403) {
            LOG.error('The agentic commerce server does not trust this SAP Commerce for site {}. Compare the key or certificate on both sides.', site)
        }
    }

    private static class Known {
        final String name
        final long until

        Known(String name, long until) {
            this.name = name
            this.until = until
        }
    }
}
