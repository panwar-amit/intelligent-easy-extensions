package com.github.panwaramit.easy.whatsapp

import de.hybris.platform.task.RetryLaterException
import de.hybris.platform.task.TaskModel
import de.hybris.platform.task.TaskRunner
import de.hybris.platform.task.TaskService
import groovy.transform.CompileStatic
import jakarta.annotation.Resource
import org.slf4j.Logger
import org.slf4j.LoggerFactory

/** The safety net: looks a moment later whether a message was answered. Usually it was. If the node stopped that took the message, another one answers now. */
@CompileStatic
class AnswerTask implements TaskRunner<TaskModel> {

    private static final long AGAIN = 10_000L
    private static final Logger LOG = LoggerFactory.getLogger(AnswerTask)

    @Resource(name = 'agenticWhatsAppAnswering')
    Answering answering

    @Override
    void run(TaskService tasks, TaskModel task) throws RetryLaterException {
        if (!answering.now((Long) task.context)) {
            RetryLaterException later = new RetryLaterException('The customer gets another answer first')
            later.delay = AGAIN
            later.method = RetryLaterException.Method.LINEAR
            throw later
        }
    }

    @Override
    void handleError(TaskService tasks, TaskModel task, Throwable error) {
        LOG.error('A message in WhatsApp got no answer: {}', error.class.simpleName, error)
    }
}
