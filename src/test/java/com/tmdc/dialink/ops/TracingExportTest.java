package com.tmdc.dialink.ops;

import com.tmdc.dialink.support.IntegrationTestBase;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/** Turning tracing export on is configuration only: TRACING_EXPORT_ENABLED and TRACING_OTLP_ENDPOINT. */
@TestPropertySource(properties = {"management.tracing.export.enabled=true",
        "management.opentelemetry.tracing.export.otlp.endpoint=http://localhost:4318/v1/traces"})
class TracingExportTest extends IntegrationTestBase {

    @Autowired
    ApplicationContext context;

    @Test
    void anOtlpTraceExporterIsConfigured() {
        assertThat(context.getBeansOfType(SpanExporter.class)).isNotEmpty();
    }
}
