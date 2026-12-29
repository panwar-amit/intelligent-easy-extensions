import com.github.panwaramit.easy.shoppingassistant.AssistantAboutController
import com.github.panwaramit.easy.shoppingassistant.AssistantConnection
import com.github.panwaramit.easy.shoppingassistant.AssistantMessagesController
import com.github.panwaramit.easy.shoppingassistant.AssistantServer

logger.info "[${extension.id}] registering beans"

easyCoreBeans {
    agenticShoppingAssistantConnection(AssistantConnection)
    agenticShoppingAssistantServer(AssistantServer)
    // The framework looks for controllers in the context of the request or above. Here every web application finds them.
    agenticShoppingAssistantAboutController(AssistantAboutController)
    agenticShoppingAssistantMessagesController(AssistantMessagesController)
}

logger.info "[${extension.id}] beans registered"
