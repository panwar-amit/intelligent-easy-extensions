package com.github.panwaramit.easy.shoppingassistant

import com.sap.cx.boosters.easyrest.controller.EasyRestServiceController
import de.hybris.platform.site.BaseSiteService
import groovy.transform.CompileStatic
import jakarta.annotation.Resource

/** Tells the storefront whether this site has an assistant, and its name. The storefront shows nothing after a 404. */
@CompileStatic
class AssistantAboutController implements EasyRestServiceController {

    @Resource(name = 'agenticShoppingAssistantServer')
    AssistantServer server

    @Resource
    BaseSiteService baseSiteService

    @Override
    Map<String, Object> execute(Map<String, Object> ctx) {
        String name = server.name(baseSiteService.currentBaseSite?.uid)
        return name ? [responseCode: 200, body: [name: name]] as Map<String, Object>
                : [responseCode: 404, body: [detail: 'This site has no assistant']] as Map<String, Object>
    }
}
