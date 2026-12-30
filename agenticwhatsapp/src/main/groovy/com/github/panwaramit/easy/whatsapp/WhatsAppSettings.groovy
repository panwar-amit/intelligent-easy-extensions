package com.github.panwaramit.easy.whatsapp

import de.hybris.platform.apiregistryservices.model.ConsumedDestinationModel
import de.hybris.platform.apiregistryservices.services.DestinationService
import de.hybris.platform.servicelayer.config.ConfigurationService
import groovy.transform.CompileStatic
import jakarta.annotation.Resource

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/** The secrets, the texts and the phone numbers. Every secret is a property and never in the database. Changed values are used at once. */
@CompileStatic
class WhatsAppSettings {

    static final String PREFIX = 'agenticwhatsapp.'
    static final String TARGET = 'agentic-whatsapp'
    static final String DESTINATION = 'agentic-whatsapp-'

    private static final Map<String, String> TEXTS = [
            welcome : 'Hello! I am the AI assistant of this shop.',
            onlyText: 'I can only read text messages. Please write what you are looking for.',
            tooLong : 'This message is too long for me. Please write it in fewer words.',
            busy    : 'I cannot answer at the moment. Please try again later.',
            failed  : 'Something went wrong. Please send your message again.',
            pay     : 'Check and pay',
            ordered : 'Thank you! Your order {order} is placed. Total: {total}.']

    @Resource
    ConfigurationService configurationService

    @Resource
    DestinationService destinationService

    /** Without all three secrets nothing is received, so a half finished setup is never open. */
    boolean isConfigured() {
        return value('appSecret') && value('verifyToken') && value('accessToken')
    }

    String getAccessToken() {
        return value('accessToken')
    }

    int getMessagesPerHour() {
        return Math.max(1, number('messagesPerHour', 30))
    }

    int getPictures() {
        return Math.min(3, Math.max(0, number('pictures', 1)))
    }

    /** One of the shop's own sentences. */
    String text(String name) {
        return value('text.' + name) ?: TEXTS[name]
    }

    /** Whether Meta knows the secret text that was entered there. */
    boolean verifies(String given) {
        return configured && same(value('verifyToken'), given ?: '')
    }

    /** Whether this text was signed with the secret of our app: "sha256=" and the HMAC in hexadecimal digits. */
    boolean signed(String text, String signature) {
        return configured && same('sha256=' + hmac(text), signature ?: '')
    }

    /** A name for a person or a message that tells nothing, but is always the same. */
    String hidden(String text) {
        return hmac('agenticwhatsapp ' + text)
    }

    /** The site that this phone number belongs to, or null. */
    String siteOf(String phoneNumberId) {
        if (!phoneNumberId) {
            return null
        }
        for (Object found : destinationService.getDestinationsByDestinationTargetId(TARGET)) {
            if (found instanceof ConsumedDestinationModel && found.active && found.id.startsWith(DESTINATION)
                    && found.url.replaceAll('/+$', '').endsWith('/' + phoneNumberId)) {
                return found.id.substring(DESTINATION.length())
            }
        }
        return null
    }

    /** Where answers of this site go to, or null if the site has no phone number. */
    ConsumedDestinationModel destination(String site) {
        def found = destinationService.getDestinationByIdAndByDestinationTargetId(DESTINATION + site, TARGET)
        return found instanceof ConsumedDestinationModel && found.active ? (ConsumedDestinationModel) found : null
    }

    private String hmac(String text) {
        Mac mac = Mac.getInstance('HmacSHA256')
        mac.init(new SecretKeySpec(value('appSecret').getBytes(StandardCharsets.UTF_8), 'HmacSHA256'))
        return HexFormat.of().formatHex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)))
    }

    /** Takes the same time wherever the difference is. */
    private static boolean same(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8))
    }

    private int number(String name, int other) {
        String found = value(name)
        return found?.isInteger() ? found.toInteger() : other
    }

    private String value(String name) {
        return configurationService.configuration.getString(PREFIX + name, '')?.trim()
    }
}
