package com.github.panwaramit.easy.shoppingassistant

import com.sap.cx.boosters.easyrest.controller.EasyRestServiceController
import de.hybris.platform.servicelayer.i18n.CommonI18NService
import de.hybris.platform.site.BaseSiteService
import groovy.json.JsonSlurper
import groovy.transform.CompileStatic
import jakarta.annotation.Resource
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes
import org.springframework.web.filter.ShallowEtagHeaderFilter

import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets

/**
 * Passes a message of the customer to the server, and its answer back while it is written (Server-Sent Events).
 * Nothing that says who the customer is goes to the server: no token, no cookie, no address.
 */
@CompileStatic
class AssistantMessagesController implements EasyRestServiceController {

    private static final Logger LOG = LoggerFactory.getLogger(AssistantMessagesController)
    private static final Set<Integer> FOR_THE_CUSTOMER = [400, 404, 409, 429] as Set<Integer>

    @Resource(name = 'agenticShoppingAssistantServer')
    AssistantServer server

    @Resource
    BaseSiteService baseSiteService

    @Resource
    CommonI18NService commonI18NService

    @Override
    Map<String, Object> execute(Map<String, Object> ctx) {
        if (!(ctx.body instanceof Map)) {
            return problem(400, 'The message is not valid')
        }
        String site = baseSiteService.currentBaseSite?.uid
        try {
            HttpResponse<InputStream> answer = server.send(site, message((Map) ctx.body))
            if (answer == null) {
                return problem(404, 'This site has no assistant')
            }
            answer.body().withCloseable { InputStream body ->
                return answer.statusCode() == 200 ? pass(body) : refused(answer.statusCode(), body)
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt()
            return problem(503, 'The assistant is not available')
        } catch (Exception e) {
            LOG.warn('The shopping assistant of site {} did not answer: {}', site, e.toString())
            return problem(503, 'The assistant is not available')
        }
    }

    /** Only what the server knows. Language and currency are those that OCC has already checked. */
    private Map<String, Object> message(Map body) {
        Map<String, Object> known = ['conversation', 'message', 'results', 'place']
                .findAll { body[it] != null }
                .collectEntries { [(it): body[it]] } as Map<String, Object>
        known.put('language', commonI18NService.currentLanguage?.isocode)
        known.put('currency', commonI18NService.currentCurrency?.isocode)
        return known
    }

    /**
     * Writes the events to the browser at once. The framework can only send an answer that is complete, so this uses the response itself.
     * Afterwards the framework adds its own small end (""), which is no event, and readers of events skip it.
     */
    private static Map<String, Object> pass(InputStream events) {
        ServletRequestAttributes current = (ServletRequestAttributes) RequestContextHolder.currentRequestAttributes()
        HttpServletResponse response = current.response
        ShallowEtagHeaderFilter.disableContentCaching(current.request) // OCC would keep the answer back to calculate its ETag
        response.status = 200
        response.contentType = 'text/event-stream;charset=UTF-8'
        response.setHeader('Cache-Control', 'no-store')
        response.setHeader('X-Accel-Buffering', 'no') // proxies must not wait for the end
        PrintWriter out = response.writer
        Reader input = new InputStreamReader(events, StandardCharsets.UTF_8)
        char[] piece = new char[4096]
        try {
            int size
            while ((size = input.read(piece)) >= 0) {
                out.write(piece, 0, size)
                if (out.checkError()) { // also flushes. The customer closed the page: closing the stream stops the model
                    break
                }
            }
        } catch (IOException e) {
            LOG.warn('The answer of the shopping assistant broke off: {}', e.toString())
        }
        return [responseCode: 200, body: ''] as Map<String, Object>
    }

    private static Map<String, Object> refused(int status, InputStream body) {
        String detail = null
        if (status in FOR_THE_CUSTOMER) {
            try {
                detail = (new JsonSlurper().parse(body, 'UTF-8') as Map).get('detail') as String
            } catch (Exception ignored) {
                // Without words from the server, the storefront has its own.
            }
            return problem(status, detail ?: '')
        }
        return problem(503, 'The assistant is not available')
    }

    private static Map<String, Object> problem(int status, String detail) {
        return [responseCode: status, body: [detail: detail]] as Map<String, Object>
    }
}
