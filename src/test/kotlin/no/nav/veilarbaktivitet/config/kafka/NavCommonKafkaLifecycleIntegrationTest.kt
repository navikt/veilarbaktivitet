package no.nav.veilarbaktivitet.config.kafka

import com.zaxxer.hikari.HikariDataSource
import io.getunleash.Unleash
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import no.nav.common.kafka.consumer.ConsumeStatus
import no.nav.common.kafka.consumer.KafkaConsumerClient
import no.nav.common.kafka.producer.KafkaProducerClient
import no.nav.common.kafka.util.KafkaPropertiesBuilder
import no.nav.veilarbaktivitet.aktivitetskort.AktivitetsKortConsumerConfig
import no.nav.veilarbaktivitet.aktivitetskort.AktivitetskortConsumer
import no.nav.veilarbaktivitet.kvp.KvpPerioderConsumerConfig
import no.nav.veilarbaktivitet.oppfolging.periode.OppfolgingsperiodeConsumerConfig
import org.apache.kafka.clients.admin.Admin
import org.apache.kafka.clients.admin.AdminClientConfig
import org.apache.kafka.clients.consumer.ConsumerConfig
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.apache.kafka.clients.producer.ProducerRecord
import org.apache.kafka.common.serialization.ByteArrayDeserializer
import org.apache.kafka.common.serialization.StringDeserializer
import org.apache.kafka.common.serialization.StringSerializer
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.InitializingBean
import org.springframework.beans.factory.getBean
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.util.TestPropertyValues
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.kafka.core.DefaultKafkaConsumerFactory
import org.springframework.kafka.test.EmbeddedKafkaKraftBroker
import org.springframework.kafka.test.utils.KafkaTestUtils
import java.time.Duration
import java.util.Properties
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(60)
class NavCommonKafkaLifecycleIntegrationTest {
    private val broker = EmbeddedKafkaKraftBroker(1, 1, INPUT_TOPIC, PERIOD_TOPIC, KVP_TOPIC, OUTPUT_TOPIC)

    @BeforeAll
    fun startBroker() = broker.afterPropertiesSet()

    @AfterAll
    fun stopBroker() = broker.destroy()

    @Test
    fun `context shutdown drains in-flight processing before destroying producer and datasource`() {
        val scenario = Scenario(broker.brokersAsString)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        scenario.handler = { record, producer, dataSource ->
            entered.countDown()
            check(release.await(10, SECONDS)) { "Handler was not released" }
            check(!dataSource.isClosed) { "Datasource closed before handler completed" }
            producer.sendSync(ProducerRecord(OUTPUT_TOPIC, record.key(), record.value()))
            ConsumeStatus.OK
        }
        val context = context(scenario)
        val executor = Executors.newSingleThreadExecutor()
        try {
            context.refresh()
            assertThat(scenario.startedDuringInitialization).isFalse()
            val producer = context.getBean<KafkaProducerClient<String, String>>("aivenProducerClient")
            val client = context.getBean("aktivitetskortConsumerClient", KafkaConsumerClient::class.java)
            val outputProperties = KafkaTestUtils.consumerProps(broker, UUID.randomUUID().toString(), false)
            DefaultKafkaConsumerFactory(outputProperties, StringDeserializer(), StringDeserializer())
                .createConsumer().use { output ->
                    broker.consumeFromAnEmbeddedTopic(output, OUTPUT_TOPIC)
                    awaitAssignment(context)
                    producer.getProducer().send(ProducerRecord(INPUT_TOPIC, "key", "in-flight")).get(10, SECONDS)
                    assertThat(entered.await(10, SECONDS)).isTrue()

                    val closing = executor.submit { context.close() }
                    await().atMost(Duration.ofSeconds(5)).until { !client.isRunning }
                    assertThat(closing.isDone).isFalse()
                    assertThat(scenario.dataSource.isClosed).isFalse()
                    release.countDown()

                    closing.get(15, SECONDS)
                    assertThat(KafkaTestUtils.getSingleRecord(output, OUTPUT_TOPIC, Duration.ofSeconds(10)).value())
                        .isEqualTo("in-flight")
                    assertThat(scenario.dataSource.isClosed).isTrue()
                    assertThatThrownBy { producer.getProducer().send(ProducerRecord(INPUT_TOPIC, "key", "closed")) }
                        .isInstanceOf(IllegalStateException::class.java)
                }
        } finally {
            release.countDown()
            try {
                context.close()
            } finally {
                executor.shutdown()
                assertThat(executor.awaitTermination(15, SECONDS)).isTrue()
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["global", "all-topics", "aktivitetskort"])
    fun `disabled consumption still has a running lifecycle and is closed by Spring`(disabled: String) {
        val scenario = Scenario(broker.brokersAsString, disabled = disabled)
        context(scenario).use { context ->
            context.refresh()
            val lifecycle = context.getBean(NavCommonKafkaConsumerLifecycle::class.java)
            val clients = context.getBeansOfType(KafkaConsumerClient::class.java)

            assertThat(lifecycle.isRunning()).isTrue()
            assertThat(clients.getValue("aktivitetskortConsumerClient").isRunning).isFalse()
            assertThat(clients.getValue("oppfolgingsperiodeConsumerClient").isRunning)
                .isEqualTo(disabled == "aktivitetskort")
            assertThat(clients.getValue("kvpPerioderConsumerClient").isRunning)
                .isEqualTo(disabled == "aktivitetskort")

            context.close()

            assertThat(lifecycle.isRunning()).isFalse()
            clients.values.forEach { client ->
                assertThatThrownBy { client.start() }.isInstanceOf(IllegalStateException::class.java)
            }
        }
    }

    @Test
    fun `failed refresh closes consumers that never reached lifecycle startup`() {
        val scenario = Scenario(broker.brokersAsString, failInitialization = true)
        context(scenario).use { context ->
            assertThatThrownBy { context.refresh() }.hasRootCauseMessage("Initialization failed")

            assertThat(scenario.startedDuringInitialization).isFalse()
            assertThat(scenario.clients).hasSize(3)
            scenario.clients.forEach { client ->
                assertThatThrownBy { client.start() }.isInstanceOf(IllegalStateException::class.java)
            }
            assertThat(scenario.dataSource.isClosed).isTrue()
        }
    }

    private fun context(scenario: Scenario) = AnnotationConfigApplicationContext().apply {
        environment.setActiveProfiles("test")
        TestPropertyValues.of("app.kafka.enabled=${scenario.disabled != "global"}").applyTo(this)
        beanFactory.registerSingleton("scenario", scenario)
        register(TestConfig::class.java)
    }

    private fun awaitAssignment(context: AnnotationConfigApplicationContext) {
        val group = context.getBean<Properties>("aktivitetskortConsumerProperties")
            .getProperty(ConsumerConfig.GROUP_ID_CONFIG)
        Admin.create(mapOf(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG to broker.brokersAsString)).use { admin ->
            await().atMost(Duration.ofSeconds(10)).until {
                admin.listGroups().all().get(5, SECONDS).any { it.groupId() == group } &&
                    admin.describeConsumerGroups(listOf(group)).all().get(5, SECONDS)
                        .getValue(group).members().any { member ->
                            member.assignment().topicPartitions().any { it.topic() == INPUT_TOPIC }
                        }
            }
        }
    }

    class Scenario(
        val brokers: String,
        val disabled: String = "",
        val failInitialization: Boolean = false
    ) {
        var startedDuringInitialization = false
        var clients = emptyList<KafkaConsumerClient>()
        lateinit var dataSource: HikariDataSource
        var handler: (ConsumerRecord<String, String>, KafkaProducerClient<String, String>, HikariDataSource) -> ConsumeStatus =
            { _, _, _ -> ConsumeStatus.OK }
    }

    @TestConfiguration(proxyBeanMethods = false)
    @Import(NavCommonKafkaConfig::class)
    class TestConfig {
        @Bean
        fun meterRegistry(): MeterRegistry = SimpleMeterRegistry()

        @Bean(destroyMethod = "close")
        fun dataSource(scenario: Scenario) = HikariDataSource().also { scenario.dataSource = it }

        @Bean
        fun unleash(scenario: Scenario): Unleash = mock<Unleash>().also {
            whenever(it.isEnabled(any<String>())).thenAnswer { invocation ->
                scenario.disabled == "all-topics" ||
                    (scenario.disabled == "aktivitetskort" &&
                        invocation.getArgument<String>(0) == "veilarbaktivitet.kafka.aktivitetskort.aiven.consumer.disabled")
            }
        }

        @Bean
        fun aktivitetskortConsumerProperties(scenario: Scenario): Properties = consumerProperties(scenario)

        @Bean
        fun consumerProperties(scenario: Scenario): Properties =
            KafkaPropertiesBuilder.consumerBuilder()
                .withBaseProperties()
                .withConsumerGroupId(UUID.randomUUID().toString())
                .withBrokerUrl(scenario.brokers)
                .withDeserializers(ByteArrayDeserializer::class.java, ByteArrayDeserializer::class.java)
                .withPollProperties(1, 500)
                .build()

        @Bean
        fun aivenProducerProperties(scenario: Scenario): Properties =
            KafkaPropertiesBuilder.producerBuilder()
                .withBaseProperties()
                .withProducerId(UUID.randomUUID().toString())
                .withBrokerUrl(scenario.brokers)
                .withSerializers(StringSerializer::class.java, StringSerializer::class.java)
                .build()

        @Bean
        fun aktivitetskortTopicConfig(
            scenario: Scenario,
            aivenProducerClient: KafkaProducerClient<String, String>,
            dataSource: HikariDataSource
        ): AktivitetsKortConsumerConfig {
            val consumer = mock<AktivitetskortConsumer>()
            whenever(consumer.consume(any())).thenAnswer { invocation ->
                scenario.handler(invocation.getArgument(0), aivenProducerClient, dataSource)
            }
            return AktivitetsKortConsumerConfig(INPUT_TOPIC, consumer)
        }

        @Bean
        fun oppfolgingsperiodeTopicConfig() = OppfolgingsperiodeConsumerConfig(PERIOD_TOPIC, mock())

        @Bean
        fun kvpPerioderTopicConfig() = KvpPerioderConsumerConfig(KVP_TOPIC, mock())

        @Bean
        fun initializationProbe(
            lifecycle: NavCommonKafkaConsumerLifecycle,
            clients: List<KafkaConsumerClient>,
            scenario: Scenario
        ) = InitializingBean {
            scenario.clients = clients
            scenario.startedDuringInitialization = lifecycle.isRunning() || clients.any { it.isRunning }
            check(!scenario.failInitialization) { "Initialization failed" }
        }
    }

    companion object {
        private const val INPUT_TOPIC = "lifecycle-input"
        private const val PERIOD_TOPIC = "lifecycle-period"
        private const val KVP_TOPIC = "lifecycle-kvp"
        private const val OUTPUT_TOPIC = "lifecycle-output"
    }
}
