package com.tmdc.dialink.ops;

import com.tmdc.dialink.support.IntegrationTestBase;
import io.micrometer.registry.otlp.OtlpMeterRegistry;
import io.micrometer.tracing.Tracer;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/** Spec 11 tracing: spans are created, but by default nothing is sent anywhere (OPEN_QUESTIONS #31). */
class TracingDefaultsTest extends IntegrationTestBase {

    @Autowired
    ApplicationContext context;

    @Test
    void spansAreCreatedButNoTracesOrMetricsArePushed() {
        assertThat(context.getBeansOfType(Tracer.class)).isNotEmpty();
        assertThat(context.getBeansOfType(SpanExporter.class)).as("no trace exporter").isEmpty();
        assertThat(context.getBeanNamesForType(OtlpMeterRegistry.class)).as("no OTLP metrics push").isEmpty();
    }
}
