import com.github.panwaramit.easy.whatsapp.AnswerTask
import com.github.panwaramit.easy.whatsapp.AnswerWriter
import com.github.panwaramit.easy.whatsapp.Answering
import com.github.panwaramit.easy.whatsapp.ConversationStore
import com.github.panwaramit.easy.whatsapp.MetaClient
import com.github.panwaramit.easy.whatsapp.OrderTask
import com.github.panwaramit.easy.whatsapp.WhatsAppSettings
import com.github.panwaramit.easy.whatsapp.web.ReceiveController
import com.github.panwaramit.easy.whatsapp.web.VerifyController

logger.info "[${extension.id}] registering beans"

easyCoreBeans {
    agenticWhatsAppSettings(WhatsAppSettings)
    agenticWhatsAppMetaClient(MetaClient)
    agenticWhatsAppConversationStore(ConversationStore)
    agenticWhatsAppAnswerWriter(AnswerWriter)
    agenticWhatsAppAnswering(Answering)
    // SAP's task engine finds both by these names
    agenticWhatsAppAnswerTask(AnswerTask)
    agenticWhatsAppOrderTask(OrderTask)
    agenticWhatsAppVerifyController(VerifyController)
    agenticWhatsAppReceiveController(ReceiveController)
}

logger.info "[${extension.id}] beans registered"
