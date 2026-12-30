package com.github.panwaramit.easy.whatsapp

import com.github.panwaramit.easy.whatsapp.models.AgenticWhatsAppConversationModel
import de.hybris.platform.core.Registry
import de.hybris.platform.core.TenantAwareThreadFactory
import groovy.transform.CompileStatic
import jakarta.annotation.Resource
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.DisposableBean

import java.util.concurrent.Callable
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Answers customers in threads of its own. Meta does not wait for a language model, and SAP's task engine looks for work only every 10 seconds
 * and keeps a transaction open while a task runs. In a thread of our own, the claim is visible to the other nodes, and no transaction waits for the model.
 */
@CompileStatic
class Answering implements DisposableBean {

    /** Longer than the server may take for an answer. After this time another node goes on if this one stopped. */
    private static final long BUSY = 300_000L
    /** People often write a thought in several messages. One answer to all of them is better, and cheaper. */
    private static final long LISTEN = 1_000L
    private static final int AT_ONCE = 8
    private static final int IN_LINE = 200
    private static final Logger LOG = LoggerFactory.getLogger(Answering)

    @Resource(name = 'agenticWhatsAppConversationStore')
    ConversationStore store

    @Resource(name = 'agenticWhatsAppAnswerWriter')
    AnswerWriter writer

    private ThreadPoolExecutor threads

    /** Answers as soon as a thread is free. If none will be, the task that was saved with the message does it later. */
    void soon(long conversation) {
        try {
            pool().submit({ answer(conversation) } as Runnable)
        } catch (RejectedExecutionException ignored) {
            LOG.warn('Too many customers write in WhatsApp at the same time. Some answers come later')
        }
    }

    /** Answers and waits until it is done. False if somebody else answers this customer now. */
    boolean now(long conversation) {
        return pool().submit({ answer(conversation) } as Callable<Boolean>).get()
    }

    private boolean answer(long id) {
        String token = store.claim(id, BUSY)
        if (token == null) {
            return false
        }
        try {
            while (true) { // the customer can write again meanwhile
                Thread.sleep(LISTEN)
                AgenticWhatsAppConversationModel conversation = store.load(id)
                List<Incoming> messages = conversation == null ? [] as List<Incoming> : store.take(conversation)
                if (messages.isEmpty() || !store.renew(id, token, BUSY)) {
                    return true
                }
                writer.answer(conversation, messages)
            }
        } catch (Exception e) {
            LOG.error('A message in WhatsApp got no answer', e)
            return true
        } finally {
            store.release(id, token)
        }
    }

    private synchronized ThreadPoolExecutor pool() {
        if (threads == null) {
            threads = new ThreadPoolExecutor(AT_ONCE, AT_ONCE, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<Runnable>(IN_LINE),
                    new TenantAwareThreadFactory(Registry.currentTenant))
            threads.allowCoreThreadTimeOut(true)
        }
        return threads
    }

    /** When the extension is removed or replaced. Answers that are being written are finished. */
    @Override
    synchronized void destroy() {
        threads?.shutdown()
    }
}
