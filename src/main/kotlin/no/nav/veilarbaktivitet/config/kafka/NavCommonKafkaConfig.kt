package no.nav.veilarbaktivitet.config.kafka

import io.getunleash.Unleash
import io.micrometer.core.instrument.MeterRegistry
import no.nav.common.kafka.consumer.KafkaConsumerClient
import no.nav.common.kafka.consumer.util.KafkaConsumerClientBuilder
import no.nav.common.kafka.producer.KafkaProducerClient
import no.nav.common.kafka.producer.util.KafkaProducerClientBuilder
import no.nav.common.kafka.util.KafkaPropertiesPreset
import no.nav.veilarbaktivitet.aktivitetskort.AktivitetsKortConsumerConfig
import no.nav.veilarbaktivitet.kvp.KvpPerioderConsumerConfig
import no.nav.veilarbaktivitet.kvp.KvpPerioderKafkaDTO
import no.nav.veilarbaktivitet.oppfolging.periode.OppfolgingsperiodeConsumerConfig
import org.apache.kafka.clients.consumer.ConsumerConfig.AUTO_OFFSET_RESET_CONFIG
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import java.util.*

/**
 * Spring's lifecycle drains consumers before bean destruction closes the producer.
 * Library shutdown hooks are disabled because JVM hooks run concurrently with Spring's hook and
 * could otherwise close the shared producer while consumers are still processing messages.
 */
@Configuration
open class NavCommonKafkaConfig(
    @Value("\${app.kafka.enabled}")
    val kafkaEnabled: String
) {

    init {
        val logger = LoggerFactory.getLogger(this::class.java)
        logger.info("Kafka enabled: $kafkaEnabled")
    }

    private fun isKafkaDisabled(unleash: Unleash, topicDisabledToggleName: String): Boolean {
        return if(kafkaEnabled != "true") true
        else unleash.isEnabled(topicDisabledToggleName)
    }

    @Bean
    open fun aktivitetskortConsumerClient(
        topicConfig: AktivitetsKortConsumerConfig,
        meterRegistry: MeterRegistry,
        aktivitetskortConsumerProperties: Properties,
        unleash: Unleash
    ): KafkaConsumerClient {
        return KafkaConsumerClientBuilder.builder()
            .withShutdownHookEnabled(false)
            .withProperties(aktivitetskortConsumerProperties)
            .withToggle { isKafkaDisabled(unleash, AKTIVITETSKORT_KAFKACONSUMER_DISABLED) }
            .withTopicConfig(
                KafkaConsumerClientBuilder.TopicConfig<String, String>()
                    .withConsumerConfig(topicConfig)
                    .withMetrics(meterRegistry)
                    .withLogging()
            ).build()
    }

    @Bean
    open fun oppfolgingsperiodeConsumerClient(
        topicConfig: OppfolgingsperiodeConsumerConfig,
        meterRegistry: MeterRegistry,
        consumerProperties: Properties,
        unleash: Unleash
    ): KafkaConsumerClient {
        return KafkaConsumerClientBuilder.builder()
            .withShutdownHookEnabled(false)
            .withProperties(consumerProperties)
            .withToggle { isKafkaDisabled(unleash, OPPFOLGINGSPERIODE_KAFKACONSUMER_DISABLED) }
            .withTopicConfig(
                KafkaConsumerClientBuilder.TopicConfig<String, String>()
                    .withConsumerConfig(topicConfig)
                    .withMetrics(meterRegistry)
                    .withLogging()
            ).build()
    }

    @Bean
    open fun kvpPerioderConsumerClient(
        topicConfig: KvpPerioderConsumerConfig,
        meterRegistry: MeterRegistry,
        consumerProperties: Properties,
        unleash: Unleash
    ): KafkaConsumerClient {
        consumerProperties[AUTO_OFFSET_RESET_CONFIG] = "latest"
        return KafkaConsumerClientBuilder.builder()
            .withShutdownHookEnabled(false)
            .withProperties(consumerProperties)
            .withToggle { isKafkaDisabled(unleash, KVP_PERIODER_KAFKACONSUMER_DISABLED) }
            .withTopicConfig(
                KafkaConsumerClientBuilder.TopicConfig<String, KvpPerioderKafkaDTO>()
                    .withConsumerConfig(topicConfig)
                    .withMetrics(meterRegistry)
                    .withLogging()
            ).build()
    }

    @Bean
    open fun navCommonKafkaConsumerLifecycle(kafkaConsumerClients: List<KafkaConsumerClient>): NavCommonKafkaConsumerLifecycle =
        NavCommonKafkaConsumerLifecycle(kafkaConsumerClients)

    @Bean
    open fun aivenProducerClient(
        aivenProducerProperties: Properties,
        meterRegistry: MeterRegistry
    ): KafkaProducerClient<String, String> {
        return KafkaProducerClientBuilder.builder<String, String>()
            .withShutdownHookEnabled(false)
            .withMetrics(meterRegistry)
            .withProperties(aivenProducerProperties)
            .build()
    }

    @Bean
    @Profile("!test")
    open fun aktivitetskortConsumerProperties(): Properties = KafkaPropertiesPreset.aivenDefaultConsumerProperties(AKTIVITETSKORT_CONSUMER_GROUP)

    @Bean
    @Profile("!test")
    open fun consumerProperties(@Value("\${app.kafka.consumer-group-id}") consumerGroupId: String): Properties
        = KafkaPropertiesPreset.aivenDefaultConsumerProperties(consumerGroupId)

    @Bean
    @Profile("!test")
    open fun aivenProducerProperties(): Properties = KafkaPropertiesPreset.aivenDefaultProducerProperties(PRODUCER_CLIENT_ID)

    companion object {
        const val CONSUMER_GROUP_ID: String = "veilarbaktivitet-consumer"
        const val AKTIVITETSKORT_CONSUMER_GROUP = "veilarbaktivitet-aktivitetskort-consumer"
        const val PRODUCER_CLIENT_ID = "veilarbaktivitet-producer"
        private const val AKTIVITETSKORT_KAFKACONSUMER_DISABLED =
            "veilarbaktivitet.kafka.aktivitetskort.aiven.consumer.disabled"
        private const val KVP_PERIODER_KAFKACONSUMER_DISABLED =
            "veilarbaktivitet.kafka.kvpperioder.aiven.consumer.disabled"
        private const val OPPFOLGINGSPERIODE_KAFKACONSUMER_DISABLED =
            "veilarbaktivitet.kafka.oppfolginsperiode.aiven.consumer.disabled"
    }
}
