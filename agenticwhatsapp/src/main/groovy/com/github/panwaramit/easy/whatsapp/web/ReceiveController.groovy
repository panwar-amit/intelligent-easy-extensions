package com.github.panwaramit.easy.whatsapp.web

import com.github.panwaramit.easy.whatsapp.Answering
import com.github.panwaramit.easy.whatsapp.ConversationStore
import com.github.panwaramit.easy.whatsapp.Incoming
import com.github.panwaramit.easy.whatsapp.WhatsAppSettings
import com.sap.cx.boosters.easyrest.controller.EasyRestServiceController
import groovy.json.JsonException
import groovy.transform.CompileStatic
import jakarta.annotation.Resource
import org.slf4j.Logger
import org.slf4j.LoggerFactory

/**
 * Takes messages from Meta. It only saves them and says "200" at once. Meta repeats a delivery that got another answer, for up to 7 days.
 */
@CompileStatic
class ReceiveController implements EasyRestServiceController {

    private static final String SIGNATURE = 'x-hub-signature-256'
    /** Later, Meta does not let a shop answer any more without a template. */
    private static final long TOO_OLD = 23 * 3_600_000L
    private static final Logger LOG = LoggerFactory.getLogger(ReceiveController)

    @Resource(name = 'agenticWhatsAppSettings')
    WhatsAppSettings settings

    @Resource(name = 'agenticWhatsAppConversationStore')
    ConversationStore store

    @Resource(name = 'agenticWhatsAppAnswering')
    Answering answering

    @Override
    Map<String, Object> execute(Map<String, Object> ctx) {
        String body = ctx.body as String ?: ''
        String signature = ((Map<String, String>) ctx.headers)?.find { String name, String value -> name.equalsIgnoreCase(SIGNATURE) }?.value
        if (!settings.signed(body, signature)) {
            LOG.warn('A message for WhatsApp was refused: WhatsApp is not set up, or the signature is wrong')
            return answer(403)
        }
        List<Incoming> messages
        try {
            messages = Incoming.read(body)
        } catch (JsonException | ClassCastException e) {
            LOG.warn('Meta sent something that cannot be read: {}', e.class.simpleName)
            return answer(200) // it would be the same the next time
        }
        Set<Long> conversations = new LinkedHashSet<>()
        for (Incoming message : messages) {
            String site = settings.siteOf(message.phoneNumberId)
            if (site && message.person && message.sentAt > System.currentTimeMillis() - TOO_OLD) {
                conversations << store.receive(site, message)
            }
        }
        // Only when all are saved, so messages that came together get one answer
        conversations.findAll { it != null }.each { Long it -> answering.soon(it) }
        return answer(200)
    }

    private static Map<String, Object> answer(int status) {
        return [responseCode: status, body: [:]] as Map<String, Object>
    }
}
