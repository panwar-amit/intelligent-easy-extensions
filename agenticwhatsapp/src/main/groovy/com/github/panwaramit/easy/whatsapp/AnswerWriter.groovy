package com.github.panwaramit.easy.whatsapp

import com.github.panwaramit.easy.shoppingassistant.AssistantServer
import com.github.panwaramit.easy.whatsapp.models.AgenticWhatsAppConversationModel
import groovy.transform.CompileStatic
import jakarta.annotation.Resource
import org.slf4j.Logger
import org.slf4j.LoggerFactory

import java.net.http.HttpResponse

/** Asks the assistant and sends what it says to the customer. */
@CompileStatic
class AnswerWriter {

    private static final int MAX_QUESTION = 1000
    private static final Logger LOG = LoggerFactory.getLogger(AnswerWriter)

    @Resource(name = 'agenticShoppingAssistantServer')
    AssistantServer server

    @Resource(name = 'agenticWhatsAppMetaClient')
    MetaClient meta

    @Resource(name = 'agenticWhatsAppConversationStore')
    ConversationStore store

    @Resource(name = 'agenticWhatsAppSettings')
    WhatsAppSettings settings

    /** Answers messages that came together with one answer, because people often write a thought in several messages. */
    void answer(AgenticWhatsAppConversationModel conversation, List<Incoming> messages) {
        String site = conversation.site
        Incoming last = messages.last()
        String question = messages*.text.findAll().join('\n').trim()
        if (!question) {
            meta.text(site, last, settings.text('onlyText'))
            return
        }
        if (question.length() > MAX_QUESTION) {
            meta.text(site, last, settings.text('tooLong'))
            return
        }
        meta.showWriting(site, last)
        boolean isNew = !conversation.sealedText
        Answer answer
        try {
            HttpResponse<InputStream> response = ask(site, conversation.sealedText, question)
            if (response?.statusCode() == 400 && !isNew) { // the server does not continue it any more, for example because it is too old
                response.body().close()
                isNew = true
                response = ask(site, null, question)
            }
            if (response == null || response.statusCode() != 200) {
                response?.body()?.close()
                LOG.warn('The assistant of site {} does not answer in WhatsApp: status {}', site, response?.statusCode() ?: 'none, the site has no assistant')
                meta.text(site, last, settings.text('busy'))
                return
            }
            answer = response.body().withCloseable { InputStream body -> Answer.read(body) }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt()
            return
        } catch (Exception e) {
            LOG.warn('The answer of the assistant of site {} broke off: {}', site, e.class.simpleName)
            meta.text(site, last, settings.text('failed'))
            return
        }
        if (!answer.conversation) {
            meta.text(site, last, settings.text('failed'))
            return
        }
        store.remember(conversation, answer.conversation)
        send(site, last, answer, isNew)
    }

    private HttpResponse<InputStream> ask(String site, String conversation, String question) {
        Map<String, Object> message = [message: question, messenger: 'whatsapp'] as Map<String, Object>
        if (conversation) {
            message.put('conversation', conversation)
        }
        return server.send(site, message)
    }

    private void send(String site, Incoming to, Answer answer, boolean isNew) {
        String text = [isNew ? settings.text('welcome') : null, answer.text].findAll().join('\n\n')
        // Meta's servers fetch the picture, so they must reach it
        answer.products.findAll { (it.imageUrl as String)?.startsWith('https://') }.take(settings.pictures).each { Map p ->
            meta.picture(site, to, p.imageUrl as String, [p.name, p.price].findAll().join('\n'))
        }
        if (answer.link == null) {
            meta.text(site, to, text ?: answer.products.collect { Map p -> [p.name, p.price].findAll().join(': ') }.join('\n'))
            return
        }
        String button = settings.text('pay')
        if (!text || text.length() > MetaClient.MAX_BUTTON_TEXT) {
            meta.text(site, to, text)
            text = answer.link.total as String
        }
        meta.button(site, to, text, button, answer.link.url as String)
        if (answer.link.watch) { // an older server does not send it
            store.watch(site, to, answer.link.watch as String)
        }
    }
}
