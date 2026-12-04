package no.nav.veilarbaktivitet.config.kafka

import no.nav.common.kafka.consumer.KafkaConsumerClient
import org.slf4j.LoggerFactory
import org.springframework.context.SmartLifecycle

class NavCommonKafkaConsumerLifecycle(
    private val clients: List<KafkaConsumerClient>
) : SmartLifecycle {
    private val log = LoggerFactory.getLogger(javaClass)

    @Volatile
    private var state = State.NEW

    @Synchronized
    override fun start() {
        check(state == State.NEW || state == State.RUNNING) {
            "Cannot restart NAV common Kafka consumers after terminal shutdown"
        }
        if (state == State.RUNNING) return

        try {
            clients.forEach { it.start() }
            state = State.RUNNING
        } catch (failure: Throwable) {
            try {
                stop()
            } catch (cleanupFailure: Throwable) {
                if (cleanupFailure !== failure) failure.addSuppressed(cleanupFailure)
            }
            throw failure
        }
    }

    @Synchronized
    override fun stop() {
        if (state == State.CLOSED) return

        state = State.CLOSING
        var failure: Throwable? = null
        clients.forEach { client ->
            try {
                client.close()
            } catch (closeFailure: Throwable) {
                log.error("Failed to close NAV common Kafka consumer {}", client.javaClass.simpleName, closeFailure)
                val previousFailure = failure
                if (previousFailure == null) {
                    failure = closeFailure
                } else if (previousFailure !== closeFailure) {
                    previousFailure.addSuppressed(closeFailure)
                }
            }
        }
        failure?.let { throw it }
        state = State.CLOSED
    }

    // Paused consumers still have a toggle worker that Spring must shut down.
    override fun isRunning(): Boolean = state == State.RUNNING || state == State.CLOSING

    // Spring's test cache pauses contexts for reuse; close() is terminal, not a pause.
    override fun isPauseable(): Boolean = false

    private enum class State { NEW, RUNNING, CLOSING, CLOSED }
}
