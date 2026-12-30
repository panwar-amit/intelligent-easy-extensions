package com.github.panwaramit.easy.whatsapp

import de.hybris.platform.apiregistryservices.model.ConsumedDestinationModel
import groovy.json.JsonOutput
import groovy.transform.CompileStatic
import jakarta.annotation.Resource
import org.slf4j.Logger
import org.slf4j.LoggerFactory

import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/** Sends messages with Meta's Graph API. The log never says to whom, or what. */
@CompileStatic
class MetaClient {

    static final int MAX_TEXT = 4096
    static final int MAX_BUTTON_TEXT = 1024
    private static final int MAX_BUTTON = 20
    private static final int WAIT = 20_000
    private static final Set<String> HERE = ['localhost', '127.0.0.1', '[::1]'] as Set<String>
    private static final Logger LOG = LoggerFactory.getLogger(MetaClient)

    @Resource(name = 'agenticWhatsAppSettings')
    WhatsAppSettings settings

    private final HttpClient client = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NEVER) // the token is for one address only
            .connectTimeout(Duration.ofSeconds(5)).build()

    /** Shows the customer that the message was read and somebody writes. Costs nothing. */
    void showWriting(String site, Incoming to) {
        post(site, [status: 'read', message_id: to.id, typing_indicator: [type: 'text']] as Map<String, Object>)
    }

    void text(String site, Incoming to, String text) {
        String rest = text
        while (rest) { // a long text needs more than one message
            int end = rest.length() <= MAX_TEXT ? rest.length() : cut(rest)
            message(site, to, 'text', [body: rest.substring(0, end), preview_url: false])
            rest = rest.substring(end).trim()
        }
    }

    void picture(String site, Incoming to, String url, String caption) {
        message(site, to, 'image', [link: url, caption: caption])
    }

    /** A text with one button that opens a page. */
    void button(String site, Incoming to, String text, String button, String url) {
        message(site, to, 'interactive', [type: 'cta_url', body: [text: text.take(MAX_BUTTON_TEXT)],
                                          action: [name: 'cta_url', parameters: [display_text: button.take(MAX_BUTTON), url: url]]])
    }

    private void message(String site, Incoming to, String type, Map content) {
        Map<String, Object> body = [recipient_type: 'individual', type: type] as Map<String, Object>
        body.put(type, content)
        if (to.phone) {
            body.put('to', to.phone)
        } else {
            body.put('recipient', to.userId)
        }
        post(site, body)
    }

    private void post(String site, Map<String, Object> body) {
        ConsumedDestinationModel destination = settings.destination(site)
        if (destination == null) {
            return
        }
        body.put('messaging_product', 'whatsapp')
        URI address = URI.create(destination.url.replaceAll('/+$', '') + '/messages')
        if (address.scheme != 'https' && !(address.host in HERE)) {
            throw new IllegalStateException("The destination ${destination.id} must use https")
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(address)
                    .timeout(Duration.ofMillis(destination.maxResponseTimeout ?: WAIT))
                    .header('Authorization', 'Bearer ' + settings.accessToken)
                    .header('Content-Type', 'application/json')
                    .POST(HttpRequest.BodyPublishers.ofString(JsonOutput.toJson(body)))
                    .build()
            int status = client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()
            if (status == 401 || status == 403) {
                LOG.error('Meta refuses the access token for site {}. It may be out of date.', site)
            } else if (status >= 300) {
                LOG.warn('Meta did not take a message for site {}: status {}', site, status)
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt()
        } catch (IOException e) {
            LOG.warn('Meta does not answer for site {}: {}', site, e.class.simpleName)
        }
    }

    /** At a line or a word if there is one. */
    private static int cut(String text) {
        int line = text.lastIndexOf('\n', MAX_TEXT)
        int word = text.lastIndexOf(' ', MAX_TEXT)
        int end = Math.max(line, word)
        return end > MAX_TEXT.intdiv(2) ? end : MAX_TEXT
    }
}
