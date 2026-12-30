package com.github.panwaramit.easy.whatsapp.web

import com.github.panwaramit.easy.whatsapp.WhatsAppSettings
import com.sap.cx.boosters.easyrest.controller.EasyRestServiceController
import groovy.transform.CompileStatic
import jakarta.annotation.Resource

/** Meta calls this once when somebody enters the address of the shop there. */
@CompileStatic
class VerifyController implements EasyRestServiceController {

    @Resource(name = 'agenticWhatsAppSettings')
    WhatsAppSettings settings

    @Override
    Map<String, Object> execute(Map<String, Object> ctx) {
        Map given = (Map) ctx.parameters ?: [:]
        String challenge = given['hub.challenge'] as String
        // Only digits and letters go back, so the address can never show a text or a page of somebody else
        if (given['hub.mode'] == 'subscribe' && challenge ==~ /\w{1,200}/ && settings.verifies(given['hub.verify_token'] as String)) {
            return [responseCode: 200, body: challenge] as Map<String, Object>
        }
        return [responseCode: 403, body: ''] as Map<String, Object>
    }
}
