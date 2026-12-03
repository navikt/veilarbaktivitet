package no.nav.veilarbaktivitet.config.kafka

import no.nav.common.kafka.consumer.KafkaConsumerClient
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doNothing
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import java.util.function.Supplier

class NavCommonKafkaConsumerLifecycleTest {
    private val first = mock<KafkaConsumerClient>()
    private val second = mock<KafkaConsumerClient>()
    private val third = mock<KafkaConsumerClient>()
    private val clients = listOf(first, second, third)
    private val lifecycle = NavCommonKafkaConsumerLifecycle(clients)

    @Test
    fun `context cache pause and restart do not close terminal-only consumers`() {
        AnnotationConfigApplicationContext().use { context ->
            context.registerBean(
                "consumerLifecycle",
                NavCommonKafkaConsumerLifecycle::class.java,
                Supplier { lifecycle }
            )
            context.refresh()

            context.pause()
            clients.forEach { verify(it, never()).close() }
            assertThat(lifecycle.isRunning()).isTrue()

            context.restart()
            clients.forEach { verify(it).start() }
            assertThat(lifecycle.isRunning()).isTrue()

            context.close()
            clients.forEach { verify(it).close() }
            assertThat(lifecycle.isRunning()).isFalse()
        }
    }

    @Test
    fun `starts clients only during lifecycle startup and remains running when consumption is paused`() {
        verifyNoInteractions(first, second, third)
        assertThat(lifecycle.isRunning()).isFalse()

        lifecycle.start()
        lifecycle.start()

        clients.forEach {
            verify(it).start()
            assertThat(it.isRunning).isFalse()
        }
        assertThat(lifecycle.isRunning()).isTrue()
    }

    @Test
    fun `terminal stop closes all clients before callback and rejects restart`() {
        lifecycle.start()
        var completed = false
        clients.forEach { client ->
            doAnswer {
                assertThat(completed).isFalse()
                null
            }.whenever(client).close()
        }

        lifecycle.stop { completed = true }
        lifecycle.stop()

        assertThat(completed).isTrue()
        assertThat(lifecycle.isRunning()).isFalse()
        clients.forEach {
            verify(it).close()
            verify(it, never()).stop()
        }
        assertThatThrownBy { lifecycle.start() }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("terminal shutdown")
    }

    @Test
    fun `failed startup closes even unstarted clients and preserves the startup failure`() {
        val failure = IllegalStateException("Cannot start consumer")
        doThrow(failure).whenever(second).start()

        assertThatThrownBy { lifecycle.start() }.isSameAs(failure)

        clients.forEach { verify(it).close() }
        verify(third, never()).start()
        assertThat(lifecycle.isRunning()).isFalse()
        assertThatThrownBy { lifecycle.start() }.isInstanceOf(IllegalStateException::class.java)
    }

    @Test
    fun `startup failure retains cleanup failure as suppressed`() {
        val failure = IllegalStateException("Cannot start consumer")
        val cleanupFailure = AssertionError("Cannot close consumer")
        doThrow(failure).whenever(second).start()
        doThrow(cleanupFailure).whenever(first).close()

        assertThatThrownBy { lifecycle.start() }.isSameAs(failure)
        assertThat(failure.suppressed).containsExactly(cleanupFailure)

        clients.forEach { verify(it).close() }
    }

    @Test
    fun `close failures do not skip other clients or report completion and can be retried`() {
        val firstFailure = IllegalStateException("Close timed out")
        val secondFailure = AssertionError("Failed to close")
        doThrow(firstFailure).whenever(first).close()
        doThrow(secondFailure).whenever(second).close()
        lifecycle.start()
        var completed = false

        assertThatThrownBy { lifecycle.stop { completed = true } }.isSameAs(firstFailure)
        assertThat(firstFailure.suppressed).containsExactly(secondFailure)

        clients.forEach { verify(it).close() }
        assertThat(completed).isFalse()
        assertThat(lifecycle.isRunning()).isTrue()
        assertThatThrownBy { lifecycle.start() }.isInstanceOf(IllegalStateException::class.java)

        doNothing().whenever(first).close()
        doNothing().whenever(second).close()
        lifecycle.stop { completed = true }

        assertThat(completed).isTrue()
        assertThat(lifecycle.isRunning()).isFalse()
    }
}
