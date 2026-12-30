package com.github.panwaramit.easy.whatsapp

import groovy.json.JsonSlurper
import groovy.transform.CompileStatic

import java.nio.charset.StandardCharsets

/** What the agentic commerce server said, collected from its events. */
@CompileStatic
class Answer {

    String text = ''
    /** With name, price and imageUrl. */
    List<Map> products = []
    /** The address where the customer checks the order and pays, its total, and "watch" to ask later whether the order was placed. */
    Map link
    /** The conversation, sealed by the server. Null if the answer broke off. */
    String conversation

    static Answer read(InputStream events) {
        Answer answer = new Answer()
        StringBuilder text = new StringBuilder()
        String name = null
        new InputStreamReader(events, StandardCharsets.UTF_8).eachLine { String line ->
            if (line.startsWith('event: ')) {
                name = line.substring(7)
            } else if (line.startsWith('data: ')) {
                Map data = (Map) new JsonSlurper().parseText(line.substring(6))
                switch (name) {
                    case 'text':
                        text.append(data.text as String)
                        break
                    case 'products':
                        answer.products.addAll((List<Map>) data.products)
                        break
                    case 'link':
                        answer.link = data
                        break
                    case 'end':
                        answer.conversation = data.conversation as String
                }
            }
        }
        answer.text = forWhatsApp(text.toString())
        return answer
    }

    /** Models like Markdown. WhatsApp writes bold with one star and shows the rest as it is. */
    static String forWhatsApp(String text) {
        return text.replaceAll(/\*\*(.+?)\*\*/, '*$1*').replaceAll(/(?m)^#{1,6}\s+/, '').trim()
    }
}
