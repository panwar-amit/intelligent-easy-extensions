package com.github.panwaramit.easy.whatsapp

import groovy.json.JsonSlurper
import groovy.transform.CompileStatic
import groovy.transform.Immutable

/** One message of a customer, as Meta delivers it. */
@CompileStatic
@Immutable
class Incoming {

    /** Meta's ID of the message. It contains the phone number, so it is only saved until the answer. */
    String id
    String phoneNumberId
    /** Meta's ID for the person in this business. It stays the same if the phone number changes, and a person can hide the number. */
    String userId
    /** Can be missing. */
    String phone
    /** Null for a picture, a voice message and so on. */
    String text
    long sentAt

    /** Who wrote. Null if Meta said neither. */
    String getPerson() {
        return userId ?: phone
    }

    private static final Set<String> SILENT = ['reaction', 'system', 'unsupported', 'ephemeral'] as Set<String>

    /** The messages in a delivery. Everything else, such as "read" notices and groups, is left out. */
    static List<Incoming> read(String json) {
        List<Incoming> found = []
        for (Map entry : maps(((Map) new JsonSlurper().parseText(json)).entry)) {
            for (Map change : maps(entry.changes)) {
                Map value = change.value instanceof Map ? (Map) change.value : [:]
                String number = value.metadata instanceof Map ? ((Map) value.metadata).phone_number_id : null
                for (Map m : maps(value.messages)) {
                    if (m.id && !m.group_id && !(m.type in SILENT)) {
                        String text = m.type == 'text' && m.text instanceof Map ? ((Map) m.text).body : null
                        found << new Incoming(id: m.id as String, phoneNumberId: number, userId: m.from_user_id as String,
                                phone: m.from as String, text: text, sentAt: seconds(m.timestamp) * 1000L)
                    }
                }
            }
        }
        return found
    }

    private static long seconds(Object value) {
        String text = value as String
        return text?.isLong() ? text.toLong() : 0L
    }

    private static List<Map> maps(Object list) {
        return list instanceof List ? ((List) list).findAll { it instanceof Map } as List<Map> : [] as List<Map>
    }
}
