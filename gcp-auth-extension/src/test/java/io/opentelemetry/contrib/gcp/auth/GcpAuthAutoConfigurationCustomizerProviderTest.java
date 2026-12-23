/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.contrib.gcp.auth;

import static io.opentelemetry.contrib.gcp.auth.GcpAuthAutoConfigurationCustomizerProvider.GCP_USER_PROJECT_ID_KEY;
import static io.opentelemetry.contrib.gcp.auth.GcpAuthAutoConfigurationCustomizerProvider.QUOTA_USER_PROJECT_HEADER;
import static io.opentelemetry.contrib.gcp.auth.GcpAuthAutoConfigurationCustomizerProvider.SIGNAL_TYPE_ALL;
import static io.opentelemetry.contrib.gcp.auth.GcpAuthAutoConfigurationCustomizerProvider.SIGNAL_TYPE_LOGS;
import static io.opentelemetry.contrib.gcp.auth.GcpAuthAutoConfigurationCustomizerProvider.SIGNAL_TYPE_METRICS;
import static io.opentelemetry.contrib.gcp.auth.GcpAuthAutoConfigurationCustomizerProvider.SIGNAL_TYPE_TRACES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.auth.oauth2.IdToken;
import com.google.auth.oauth2.IdTokenProvider;
import com.google.auth.oauth2.ServiceAccountCredentials;
import com.google.auto.value.AutoValue;
import com.google.common.collect.ImmutableMap;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.LongCounter;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.common.ComponentLoader;
import io.opentelemetry.context.Scope;
import io.opentelemetry.exporter.otlp.http.logs.OtlpHttpLogRecordExporter;
import io.opentelemetry.exporter.otlp.http.logs.OtlpHttpLogRecordExporterBuilder;
import io.opentelemetry.exporter.otlp.http.metrics.OtlpHttpMetricExporter;
import io.opentelemetry.exporter.otlp.http.metrics.OtlpHttpMetricExporterBuilder;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporterBuilder;
import io.opentelemetry.exporter.otlp.logs.OtlpGrpcLogRecordExporter;
import io.opentelemetry.exporter.otlp.logs.OtlpGrpcLogRecordExporterBuilder;
import io.opentelemetry.exporter.otlp.metrics.OtlpGrpcMetricExporter;
import io.opentelemetry.exporter.otlp.metrics.OtlpGrpcMetricExporterBuilder;
import io.opentelemetry.exporter.otlp.trace.OtlpGrpcSpanExporter;
import io.opentelemetry.exporter.otlp.trace.OtlpGrpcSpanExporterBuilder;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.autoconfigure.AutoConfiguredOpenTelemetrySdk;
import io.opentelemetry.sdk.autoconfigure.AutoConfiguredOpenTelemetrySdkBuilder;
import io.opentelemetry.sdk.autoconfigure.internal.SpiHelper;
import io.opentelemetry.sdk.autoconfigure.spi.ConfigProperties;
import io.opentelemetry.sdk.autoconfigure.spi.ConfigurationException;
import io.opentelemetry.sdk.autoconfigure.spi.logs.ConfigurableLogRecordExporterProvider;
import io.opentelemetry.sdk.autoconfigure.spi.metrics.ConfigurableMetricExporterProvider;
import io.opentelemetry.sdk.autoconfigure.spi.traces.ConfigurableSpanExporterProvider;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.common.export.MemoryMode;
import io.opentelemetry.sdk.logs.data.LogRecordData;
import io.opentelemetry.sdk.logs.export.LogRecordExporter;
import io.opentelemetry.sdk.metrics.Aggregation;
import io.opentelemetry.sdk.metrics.InstrumentType;
import io.opentelemetry.sdk.metrics.data.AggregationTemporality;
import io.opentelemetry.sdk.metrics.data.MetricData;
import io.opentelemetry.sdk.metrics.export.MetricExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.AbstractMap.SimpleEntry;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Stream;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junitpioneer.jupiter.ClearSystemProperty;
import org.junitpioneer.jupiter.SetSystemProperty;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.MockitoAnnotations;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.stubbing.Answer;

@ExtendWith(MockitoExtension.class)
class GcpAuthAutoConfigurationCustomizerProviderTest {

  private static final String DUMMY_GCP_RESOURCE_PROJECT_ID = "my-gcp-resource-project-id";
  private static final String DUMMY_GCP_QUOTA_PROJECT_ID = "my-gcp-quota-project-id";
  private static final Random TEST_RANDOM = new Random();
  private static final long WORK_LOOP_VALUE = 42L;

  @Mock private GoogleCredentials mockedGoogleCredentials;

  @Captor private ArgumentCaptor<Supplier<Map<String, String>>> traceHeaderSupplierCaptor;
  @Captor private ArgumentCaptor<Supplier<Map<String, String>>> metricHeaderSupplierCaptor;
  @Captor private ArgumentCaptor<Supplier<Map<String, String>>> logRecordHeaderSupplierCaptor;

  private static final ImmutableMap<String, String> defaultOtelPropertiesSpanExporter =
      ImmutableMap.of(
          "otel.exporter.otlp.traces.endpoint",
          "https://telemetry.googleapis.com/v1/traces",
          "otel.traces.exporter",
          "otlp",
          "otel.metrics.exporter",
          "none",
          "otel.logs.exporter",
          "none",
          "otel.resource.attributes",
          "foo=bar");

  private static final ImmutableMap<String, String> defaultOtelPropertiesMetricExporter =
      ImmutableMap.of(
          "otel.exporter.otlp.metrics.endpoint",
          "https://telemetry.googleapis.com/v1/metrics",
          "otel.traces.exporter",
          "none",
          "otel.metrics.exporter",
          "otlp",
          "otel.logs.exporter",
          "none",
          "otel.resource.attributes",
          "foo=bar");

  private static final ImmutableMap<String, String> defaultOtelPropertiesLogRecordExporter =
      ImmutableMap.of(
          "otel.exporter.otlp.logs.endpoint",
          "https://telemetry.googleapis.com/v1/logs",
          "otel.traces.exporter",
          "none",
          "otel.metrics.exporter",
          "none",
          "otel.logs.exporter",
          "otlp",
          "otel.resource.attributes",
          "foo=bar");

  @BeforeEach
  public void setup() {
    MockitoAnnotations.openMocks(this);
  }

  // TODO: Use parameterized test for testing traces customizer for http & grpc.
  @Test
  void testTraceCustomizerOtlpHttp() {
    // Set resource project system property
    System.setProperty(
        ConfigurableOption.GOOGLE_CLOUD_PROJECT.getSystemProperty(), DUMMY_GCP_RESOURCE_PROJECT_ID);
    System.setProperty(
        ConfigurableOption.GOOGLE_OTEL_AUTH_TARGET_SIGNALS.getSystemProperty(), SIGNAL_TYPE_TRACES);
    // Prepare mocks
    prepareMockBehaviorForGoogleCredentials();
    OtlpHttpSpanExporter mockOtlpHttpSpanExporter = mock(OtlpHttpSpanExporter.class);
    OtlpHttpSpanExporterBuilder otlpSpanExporterBuilder = OtlpHttpSpanExporter.builder();
    OtlpHttpSpanExporterBuilder spyOtlpHttpSpanExporterBuilder =
        Mockito.spy(otlpSpanExporterBuilder);
    when(spyOtlpHttpSpanExporterBuilder.build()).thenReturn(mockOtlpHttpSpanExporter);

    when(mockOtlpHttpSpanExporter.shutdown()).thenReturn(CompletableResultCode.ofSuccess());
    List<SpanData> exportedSpans = new ArrayList<>();
    when(mockOtlpHttpSpanExporter.export(any()))
        .thenAnswer(invocationOnMock -> {
          exportedSpans.addAll(invocationOnMock.getArgument(0));
          return CompletableResultCode.ofSuccess();
        });
    Mockito.when(mockOtlpHttpSpanExporter.toBuilder()).thenReturn(spyOtlpHttpSpanExporterBuilder);

    // begin assertions
    try (MockedStatic<GoogleCredentials> googleCredentialsMockedStatic =
        Mockito.mockStatic(GoogleCredentials.class)) {
      googleCredentialsMockedStatic
          .when(GoogleCredentials::getApplicationDefault)
          .thenReturn(mockedGoogleCredentials);

      OpenTelemetrySdk sdk = buildOpenTelemetrySdkWithExporter(mockOtlpHttpSpanExporter);
      generateTestSpan(sdk);
      CompletableResultCode code = sdk.shutdown();
      CompletableResultCode joinResult = code.join(10, TimeUnit.SECONDS);
      assertThat(joinResult.isSuccess()).isTrue();

      Mockito.verify(mockOtlpHttpSpanExporter, Mockito.times(1)).toBuilder();
      Mockito.verify(spyOtlpHttpSpanExporterBuilder, Mockito.times(1))
          .setHeaders(traceHeaderSupplierCaptor.capture());
      assertThat(traceHeaderSupplierCaptor.getValue().get().size()).isEqualTo(2);
      assertThat(authHeadersQuotaProjectIsPresent(traceHeaderSupplierCaptor.getValue().get()))
          .isTrue();

      Mockito.verify(mockOtlpHttpSpanExporter, Mockito.atLeast(1)).export(Mockito.anyCollection());

      assertThat(exportedSpans)
          .hasSizeGreaterThan(0)
          .allSatisfy(spanData -> {
            assertThat(spanData.getResource().getAttributes().asMap())
                .containsEntry(
                    AttributeKey.stringKey(GCP_USER_PROJECT_ID_KEY), DUMMY_GCP_RESOURCE_PROJECT_ID)
                .containsEntry(AttributeKey.stringKey("foo"), "bar");
            assertThat(spanData.getAttributes().asMap())
                .containsKey(AttributeKey.longKey("work_loop"));
          });
    }
  }

  @Test
  void testTraceCustomizerOtlpGrpc() {
    // Set resource project system property
    System.setProperty(
        ConfigurableOption.GOOGLE_CLOUD_PROJECT.getSystemProperty(), DUMMY_GCP_RESOURCE_PROJECT_ID);
    System.setProperty(
        ConfigurableOption.GOOGLE_OTEL_AUTH_TARGET_SIGNALS.getSystemProperty(), SIGNAL_TYPE_TRACES);
    // Prepare mocks
    prepareMockBehaviorForGoogleCredentials();
    OtlpGrpcSpanExporter mockOtlpGrpcSpanExporter = Mockito.mock(OtlpGrpcSpanExporter.class);
    OtlpGrpcSpanExporterBuilder spyOtlpGrpcSpanExporterBuilder =
        Mockito.spy(OtlpGrpcSpanExporter.builder());
    List<SpanData> exportedSpans = new ArrayList<>();
    configureGrpcMockSpanExporter(
        mockOtlpGrpcSpanExporter, spyOtlpGrpcSpanExporterBuilder, exportedSpans);

    // begin assertions
    try (MockedStatic<GoogleCredentials> googleCredentialsMockedStatic =
        Mockito.mockStatic(GoogleCredentials.class)) {
      googleCredentialsMockedStatic
          .when(GoogleCredentials::getApplicationDefault)
          .thenReturn(mockedGoogleCredentials);

      OpenTelemetrySdk sdk = buildOpenTelemetrySdkWithExporter(mockOtlpGrpcSpanExporter);
      generateTestSpan(sdk);
      CompletableResultCode code = sdk.shutdown();
      CompletableResultCode joinResult = code.join(10, TimeUnit.SECONDS);
      assertThat(joinResult.isSuccess()).isTrue();

      Mockito.verify(mockOtlpGrpcSpanExporter, Mockito.times(1)).toBuilder();
      Mockito.verify(spyOtlpGrpcSpanExporterBuilder, Mockito.times(1))
          .setHeaders(traceHeaderSupplierCaptor.capture());
      assertThat(traceHeaderSupplierCaptor.getValue().get().size()).isEqualTo(2);
      assertThat(authHeadersQuotaProjectIsPresent(traceHeaderSupplierCaptor.getValue().get()))
          .isTrue();

      Mockito.verify(mockOtlpGrpcSpanExporter, Mockito.atLeast(1)).export(Mockito.anyCollection());

      assertThat(exportedSpans)
          .hasSizeGreaterThan(0)
          .allSatisfy(spanData -> {
            assertThat(spanData.getResource().getAttributes().asMap())
                .containsEntry(
                    AttributeKey.stringKey(GCP_USER_PROJECT_ID_KEY), DUMMY_GCP_RESOURCE_PROJECT_ID)
                .containsEntry(AttributeKey.stringKey("foo"), "bar");
            assertThat(spanData.getAttributes().asMap())
                .containsKey(AttributeKey.longKey("work_loop"));
          });
    }
  }

  // TODO: Use parameterized test for testing metrics customizer for http & grpc.
  @Test
  void testMetricCustomizerOtlpHttp() {
    // Set resource project system property
    System.setProperty(
        ConfigurableOption.GOOGLE_CLOUD_PROJECT.getSystemProperty(), DUMMY_GCP_RESOURCE_PROJECT_ID);
    System.setProperty(
        ConfigurableOption.GOOGLE_OTEL_AUTH_TARGET_SIGNALS.getSystemProperty(),
        SIGNAL_TYPE_METRICS);
    // Prepare mocks
    prepareMockBehaviorForGoogleCredentials();
    OtlpHttpMetricExporter mockOtlpHttpMetricExporter = Mockito.mock(OtlpHttpMetricExporter.class);
    OtlpHttpMetricExporterBuilder otlpMetricExporterBuilder = OtlpHttpMetricExporter.builder();
    OtlpHttpMetricExporterBuilder spyOtlpHttpMetricExporterBuilder =
        Mockito.spy(otlpMetricExporterBuilder);
    List<MetricData> exportedMetrics = new ArrayList<>();
    configureHttpMockMetricExporter(
        mockOtlpHttpMetricExporter, spyOtlpHttpMetricExporterBuilder, exportedMetrics);

    // begin assertions
    try (MockedStatic<GoogleCredentials> googleCredentialsMockedStatic =
        Mockito.mockStatic(GoogleCredentials.class)) {
      googleCredentialsMockedStatic
          .when(GoogleCredentials::getApplicationDefault)
          .thenReturn(mockedGoogleCredentials);

      OpenTelemetrySdk sdk = buildOpenTelemetrySdkWithExporter(mockOtlpHttpMetricExporter);
      generateTestMetric(sdk);
      CompletableResultCode code = sdk.shutdown();
      CompletableResultCode joinResult = code.join(10, TimeUnit.SECONDS);
      assertThat(joinResult.isSuccess()).isTrue();

      Mockito.verify(mockOtlpHttpMetricExporter, Mockito.times(1)).toBuilder();
      Mockito.verify(spyOtlpHttpMetricExporterBuilder, Mockito.times(1))
          .setHeaders(metricHeaderSupplierCaptor.capture());
      assertThat(metricHeaderSupplierCaptor.getValue().get().size()).isEqualTo(2);
      assertThat(authHeadersQuotaProjectIsPresent(metricHeaderSupplierCaptor.getValue().get()))
          .isTrue();

      Mockito.verify(mockOtlpHttpMetricExporter, Mockito.atLeast(1))
          .export(Mockito.anyCollection());

      assertThat(exportedMetrics)
          .hasSizeGreaterThan(0)
          .allSatisfy(metricData -> {
            assertThat(metricData.getResource().getAttributes().asMap())
                .containsEntry(
                    AttributeKey.stringKey(GCP_USER_PROJECT_ID_KEY), DUMMY_GCP_RESOURCE_PROJECT_ID)
                .containsEntry(AttributeKey.stringKey("foo"), "bar");
            assertThat(metricData.getLongSumData().getPoints())
                .hasSizeGreaterThan(0)
                .allSatisfy(longPointData -> {
                  assertThat(longPointData.getAttributes().asMap())
                      .containsKey(AttributeKey.longKey("work_loop"));
                });
          });
    }
  }

  @Test
  void testMetricCustomizerOtlpGrpc() {
    // Set resource project system property
    System.setProperty(
        ConfigurableOption.GOOGLE_CLOUD_PROJECT.getSystemProperty(), DUMMY_GCP_RESOURCE_PROJECT_ID);
    System.setProperty(
        ConfigurableOption.GOOGLE_OTEL_AUTH_TARGET_SIGNALS.getSystemProperty(),
        SIGNAL_TYPE_METRICS);
    // Prepare mocks
    prepareMockBehaviorForGoogleCredentials();
    OtlpGrpcMetricExporter mockOtlpGrpcMetricExporter = Mockito.mock(OtlpGrpcMetricExporter.class);
    OtlpGrpcMetricExporterBuilder otlpMetricExporterBuilder = OtlpGrpcMetricExporter.builder();
    OtlpGrpcMetricExporterBuilder spyOtlpGrpcMetricExporterBuilder =
        Mockito.spy(otlpMetricExporterBuilder);
    List<MetricData> exportedMetrics = new ArrayList<>();
    configureGrpcMockMetricExporter(
        mockOtlpGrpcMetricExporter, spyOtlpGrpcMetricExporterBuilder, exportedMetrics);

    // begin assertions
    try (MockedStatic<GoogleCredentials> googleCredentialsMockedStatic =
        Mockito.mockStatic(GoogleCredentials.class)) {
      googleCredentialsMockedStatic
          .when(GoogleCredentials::getApplicationDefault)
          .thenReturn(mockedGoogleCredentials);

      OpenTelemetrySdk sdk = buildOpenTelemetrySdkWithExporter(mockOtlpGrpcMetricExporter);
      generateTestMetric(sdk);
      CompletableResultCode code = sdk.shutdown();
      CompletableResultCode joinResult = code.join(10, TimeUnit.SECONDS);
      assertThat(joinResult.isSuccess()).isTrue();

      Mockito.verify(mockOtlpGrpcMetricExporter, Mockito.times(1)).toBuilder();
      Mockito.verify(spyOtlpGrpcMetricExporterBuilder, Mockito.times(1))
          .setHeaders(metricHeaderSupplierCaptor.capture());
      assertThat(metricHeaderSupplierCaptor.getValue().get().size()).isEqualTo(2);
      assertThat(authHeadersQuotaProjectIsPresent(metricHeaderSupplierCaptor.getValue().get()))
          .isTrue();

      Mockito.verify(mockOtlpGrpcMetricExporter, Mockito.atLeast(1))
          .export(Mockito.anyCollection());

      assertThat(exportedMetrics)
          .hasSizeGreaterThan(0)
          .allSatisfy(metricData -> {
            assertThat(metricData.getResource().getAttributes().asMap())
                .containsEntry(
                    AttributeKey.stringKey(GCP_USER_PROJECT_ID_KEY), DUMMY_GCP_RESOURCE_PROJECT_ID)
                .containsEntry(AttributeKey.stringKey("foo"), "bar");
            assertThat(metricData.getLongSumData().getPoints())
                .hasSizeGreaterThan(0)
                .allSatisfy(longPointData -> {
                  assertThat(longPointData.getAttributes().asMap())
                      .containsKey(AttributeKey.longKey("work_loop"));
                });
          });
    }
  }

  // TODO: Use parameterized test for testing logs customizer for http & grpc.
  @Test
  void testLogRecordCustomizerOtlpHttp() {
    // Set resource project system property
    System.setProperty(
        ConfigurableOption.GOOGLE_CLOUD_PROJECT.getSystemProperty(), DUMMY_GCP_RESOURCE_PROJECT_ID);
    System.setProperty(
        ConfigurableOption.GOOGLE_OTEL_AUTH_TARGET_SIGNALS.getSystemProperty(), SIGNAL_TYPE_LOGS);
    // Prepare mocks
    prepareMockBehaviorForGoogleCredentials();
    OtlpHttpLogRecordExporter mockOtlpHttpLogRecordExporter =
        Mockito.mock(OtlpHttpLogRecordExporter.class);
    OtlpHttpLogRecordExporterBuilder otlpLogRecordExporterBuilder =
        OtlpHttpLogRecordExporter.builder();
    OtlpHttpLogRecordExporterBuilder spyOtlpHttpLogRecordExporterBuilder =
        Mockito.spy(otlpLogRecordExporterBuilder);
    List<LogRecordData> exportedLogRecords = new ArrayList<>();
    configureHttpMockLogRecordExporter(
        mockOtlpHttpLogRecordExporter, spyOtlpHttpLogRecordExporterBuilder, exportedLogRecords);

    // begin assertions
    try (MockedStatic<GoogleCredentials> googleCredentialsMockedStatic =
        Mockito.mockStatic(GoogleCredentials.class)) {
      googleCredentialsMockedStatic
          .when(GoogleCredentials::getApplicationDefault)
          .thenReturn(mockedGoogleCredentials);

      OpenTelemetrySdk sdk = buildOpenTelemetrySdkWithExporter(mockOtlpHttpLogRecordExporter);
      generateTestLogRecord(sdk);
      CompletableResultCode code = sdk.shutdown();
      CompletableResultCode joinResult = code.join(10, TimeUnit.SECONDS);
      assertThat(joinResult.isSuccess()).isTrue();

      Mockito.verify(mockOtlpHttpLogRecordExporter, Mockito.times(1)).toBuilder();
      Mockito.verify(spyOtlpHttpLogRecordExporterBuilder, Mockito.times(1))
          .setHeaders(logRecordHeaderSupplierCaptor.capture());
      assertThat(logRecordHeaderSupplierCaptor.getValue().get().size()).isEqualTo(2);
      assertThat(authHeadersQuotaProjectIsPresent(logRecordHeaderSupplierCaptor.getValue().get()))
          .isTrue();

      Mockito.verify(mockOtlpHttpLogRecordExporter, Mockito.atLeast(1))
          .export(Mockito.anyCollection());

      assertThat(exportedLogRecords)
          .hasSizeGreaterThan(0)
          .allSatisfy(logRecordData -> {
            assertThat(logRecordData.getResource().getAttributes().asMap())
                .containsEntry(
                    AttributeKey.stringKey(GCP_USER_PROJECT_ID_KEY), DUMMY_GCP_RESOURCE_PROJECT_ID)
                .containsEntry(AttributeKey.stringKey("foo"), "bar");
            assertThat(logRecordData.getAttributes().asMap())
                .containsKey(AttributeKey.longKey("work_loop"));
          });
    }
  }

  @Test
  void testLogRecordCustomizerOtlpGrpc() {
    // Set resource project system property
    System.setProperty(
        ConfigurableOption.GOOGLE_CLOUD_PROJECT.getSystemProperty(), DUMMY_GCP_RESOURCE_PROJECT_ID);
    System.setProperty(
        ConfigurableOption.GOOGLE_OTEL_AUTH_TARGET_SIGNALS.getSystemProperty(), SIGNAL_TYPE_LOGS);
    // Prepare mocks
    prepareMockBehaviorForGoogleCredentials();
    OtlpGrpcLogRecordExporter mockOtlpGrpcLogRecordExporter =
        Mockito.mock(OtlpGrpcLogRecordExporter.class);
    OtlpGrpcLogRecordExporterBuilder otlpLogRecordExporterBuilder =
        OtlpGrpcLogRecordExporter.builder();
    OtlpGrpcLogRecordExporterBuilder spyOtlpGrpcLogRecordExporterBuilder =
        Mockito.spy(otlpLogRecordExporterBuilder);
    List<LogRecordData> exportedLogRecords = new ArrayList<>();
    configureGrpcMockLogRecordExporter(
        mockOtlpGrpcLogRecordExporter, spyOtlpGrpcLogRecordExporterBuilder, exportedLogRecords);

    // begin assertions
    try (MockedStatic<GoogleCredentials> googleCredentialsMockedStatic =
        Mockito.mockStatic(GoogleCredentials.class)) {
      googleCredentialsMockedStatic
          .when(GoogleCredentials::getApplicationDefault)
          .thenReturn(mockedGoogleCredentials);

      OpenTelemetrySdk sdk = buildOpenTelemetrySdkWithExporter(mockOtlpGrpcLogRecordExporter);
      generateTestLogRecord(sdk);
      CompletableResultCode code = sdk.shutdown();
      CompletableResultCode joinResult = code.join(10, TimeUnit.SECONDS);
      assertThat(joinResult.isSuccess()).isTrue();

      Mockito.verify(mockOtlpGrpcLogRecordExporter, Mockito.times(1)).toBuilder();
      Mockito.verify(spyOtlpGrpcLogRecordExporterBuilder, Mockito.times(1))
          .setHeaders(logRecordHeaderSupplierCaptor.capture());
      assertThat(logRecordHeaderSupplierCaptor.getValue().get().size()).isEqualTo(2);
      assertThat(authHeadersQuotaProjectIsPresent(logRecordHeaderSupplierCaptor.getValue().get()))
          .isTrue();

      Mockito.verify(mockOtlpGrpcLogRecordExporter, Mockito.atLeast(1))
          .export(Mockito.anyCollection());

      assertThat(exportedLogRecords)
          .hasSizeGreaterThan(0)
          .allSatisfy(logRecordData -> {
            assertThat(logRecordData.getResource().getAttributes().asMap())
                .containsEntry(
                    AttributeKey.stringKey(GCP_USER_PROJECT_ID_KEY), DUMMY_GCP_RESOURCE_PROJECT_ID)
                .containsEntry(AttributeKey.stringKey("foo"), "bar");
            assertThat(logRecordData.getAttributes().asMap())
                .containsKey(AttributeKey.longKey("work_loop"));
          });
    }
  }

  @Test
  void testCustomizerFailWithMissingResourceProject() {
    System.setProperty(
        ConfigurableOption.GOOGLE_OTEL_AUTH_TARGET_SIGNALS.getSystemProperty(), SIGNAL_TYPE_ALL);
    OtlpGrpcSpanExporter mockOtlpGrpcSpanExporter = Mockito.mock(OtlpGrpcSpanExporter.class);
    try (MockedStatic<GoogleCredentials> googleCredentialsMockedStatic =
        Mockito.mockStatic(GoogleCredentials.class)) {
      googleCredentialsMockedStatic
          .when(GoogleCredentials::getApplicationDefault)
          .thenReturn(mockedGoogleCredentials);

      assertThatThrownBy(() -> buildOpenTelemetrySdkWithExporter(mockOtlpGrpcSpanExporter))
          .isInstanceOf(ConfigurationException.class);
    }
  }

  @Test
  void testCustomizerFailWithMissingResourceProjectWhenLogsTargeted() {
    System.setProperty(
        ConfigurableOption.GOOGLE_OTEL_AUTH_TARGET_SIGNALS.getSystemProperty(), SIGNAL_TYPE_LOGS);
    OtlpGrpcLogRecordExporter mockOtlpGrpcLogRecordExporter =
        Mockito.mock(OtlpGrpcLogRecordExporter.class);
    try (MockedStatic<GoogleCredentials> googleCredentialsMockedStatic =
        Mockito.mockStatic(GoogleCredentials.class)) {
      googleCredentialsMockedStatic
          .when(GoogleCredentials::getApplicationDefault)
          .thenReturn(mockedGoogleCredentials);

      assertThatThrownBy(() -> buildOpenTelemetrySdkWithExporter(mockOtlpGrpcLogRecordExporter))
          .isInstanceOf(ConfigurationException.class);
    }
  }

  @ParameterizedTest
  @MethodSource("provideQuotaBehaviorTestCases")
  @SuppressWarnings("CannotMockMethod")
  void testQuotaProjectBehavior(QuotaProjectIdTestBehavior testCase) throws IOException {
    // Set resource project system property
    System.setProperty(
        ConfigurableOption.GOOGLE_CLOUD_PROJECT.getSystemProperty(), DUMMY_GCP_RESOURCE_PROJECT_ID);
    System.setProperty(
        ConfigurableOption.GOOGLE_OTEL_AUTH_TARGET_SIGNALS.getSystemProperty(), SIGNAL_TYPE_ALL);

    // Prepare request metadata
    AccessToken fakeAccessToken = new AccessToken("fake", Date.from(Instant.now()));
    ImmutableMap<String, List<String>> mockedRequestMetadata;
    if (testCase.getIsQuotaProjectPresentInMetadata()) {
      mockedRequestMetadata =
          ImmutableMap.of(
              "Authorization",
              Collections.singletonList("Bearer " + fakeAccessToken.getTokenValue()),
              QUOTA_USER_PROJECT_HEADER,
              Collections.singletonList(DUMMY_GCP_QUOTA_PROJECT_ID));
    } else {
      mockedRequestMetadata =
          ImmutableMap.of(
              "Authorization",
              Collections.singletonList("Bearer " + fakeAccessToken.getTokenValue()));
    }
    // mock credentials to return the prepared request metadata
    Mockito.when(mockedGoogleCredentials.getRequestMetadata()).thenReturn(mockedRequestMetadata);

    // configure environment according to test case
    String quotaProjectId = testCase.getUserSpecifiedQuotaProjectId(); // maybe empty string
    if (quotaProjectId != null) {
      // user specified a quota project id
      System.setProperty(
          ConfigurableOption.GOOGLE_CLOUD_QUOTA_PROJECT.getSystemProperty(), quotaProjectId);
    }

    // prepare mock exporter
    OtlpGrpcSpanExporter mockOtlpGrpcSpanExporter = Mockito.mock(OtlpGrpcSpanExporter.class);
    OtlpGrpcSpanExporterBuilder spyOtlpGrpcSpanExporterBuilder =
        Mockito.spy(OtlpGrpcSpanExporter.builder());
    List<SpanData> exportedSpans = new ArrayList<>();
    configureGrpcMockSpanExporter(
        mockOtlpGrpcSpanExporter, spyOtlpGrpcSpanExporterBuilder, exportedSpans);

    try (MockedStatic<GoogleCredentials> googleCredentialsMockedStatic =
        Mockito.mockStatic(GoogleCredentials.class)) {
      googleCredentialsMockedStatic
          .when(GoogleCredentials::getApplicationDefault)
          .thenReturn(mockedGoogleCredentials);

      // Export telemetry to capture headers in the export calls
      OpenTelemetrySdk sdk = buildOpenTelemetrySdkWithExporter(mockOtlpGrpcSpanExporter);
      generateTestSpan(sdk);
      CompletableResultCode code = sdk.shutdown();
      CompletableResultCode joinResult = code.join(10, TimeUnit.SECONDS);
      assertThat(joinResult.isSuccess()).isTrue();
      Mockito.verify(spyOtlpGrpcSpanExporterBuilder, Mockito.times(1))
          .setHeaders(traceHeaderSupplierCaptor.capture());

      // assert that the Authorization bearer token header is present
      Map<String, String> exportHeaders = traceHeaderSupplierCaptor.getValue().get();
      assertThat(exportHeaders).containsEntry("Authorization", "Bearer fake");

      if (testCase.getExpectedQuotaProjectInHeader() == null) {
        // there should be no user quota project header
        assertThat(exportHeaders).doesNotContainKey(QUOTA_USER_PROJECT_HEADER);
      } else {
        // there should be user quota project header with expected value
        assertThat(exportHeaders)
            .containsEntry(QUOTA_USER_PROJECT_HEADER, testCase.getExpectedQuotaProjectInHeader());
      }
    }
  }

  @ParameterizedTest
  @MethodSource("provideProjectIdBehaviorTestCases")
  @ClearSystemProperty(key = "google.cloud.project")
  @ClearSystemProperty(key = "google.otel.auth.target.signals")
  @SuppressWarnings("CannotMockMethod")
  void testProjectIdBehavior(ProjectIdTestBehavior testCase) throws IOException {

    // configure environment according to test case
    String userSpecifiedProjectId = testCase.getUserSpecifiedProjectId();
    if (userSpecifiedProjectId != null) {
      System.setProperty(
          ConfigurableOption.GOOGLE_CLOUD_PROJECT.getSystemProperty(), userSpecifiedProjectId);
    }
    System.setProperty(
        ConfigurableOption.GOOGLE_OTEL_AUTH_TARGET_SIGNALS.getSystemProperty(), SIGNAL_TYPE_TRACES);

    // prepare request metadata (may or may not be called depending on test scenario)
    AccessToken fakeAccessToken = new AccessToken("fake", Date.from(Instant.now()));
    ImmutableMap<String, List<String>> mockedRequestMetadata =
        ImmutableMap.of(
            "Authorization",
            Collections.singletonList("Bearer " + fakeAccessToken.getTokenValue()));
    Mockito.lenient()
        .when(mockedGoogleCredentials.getRequestMetadata())
        .thenReturn(mockedRequestMetadata);

    // only mock getProjectId() if it will be called (i.e., user didn't specify project ID)
    boolean shouldFallbackToCredentials =
        userSpecifiedProjectId == null || userSpecifiedProjectId.isEmpty();
    if (shouldFallbackToCredentials) {
      Mockito.when(mockedGoogleCredentials.getProjectId())
          .thenReturn(testCase.getCredentialsProjectId());
    }

    // prepare mock exporter
    OtlpGrpcSpanExporter mockOtlpGrpcSpanExporter = Mockito.mock(OtlpGrpcSpanExporter.class);
    OtlpGrpcSpanExporterBuilder spyOtlpGrpcSpanExporterBuilder =
        Mockito.spy(OtlpGrpcSpanExporter.builder());
    List<SpanData> exportedSpans = new ArrayList<>();
    configureGrpcMockSpanExporter(
        mockOtlpGrpcSpanExporter, spyOtlpGrpcSpanExporterBuilder, exportedSpans);

    try (MockedStatic<GoogleCredentials> googleCredentialsMockedStatic =
        Mockito.mockStatic(GoogleCredentials.class)) {
      googleCredentialsMockedStatic
          .when(GoogleCredentials::getApplicationDefault)
          .thenReturn(mockedGoogleCredentials);

      if (testCase.getExpectedToThrow()) {
        // expect exception to be thrown when project ID is not available
        assertThatThrownBy(() -> buildOpenTelemetrySdkWithExporter(mockOtlpGrpcSpanExporter))
            .isInstanceOf(ConfigurationException.class);
        // verify getProjectId() was called to attempt fallback
        Mockito.verify(mockedGoogleCredentials, Mockito.times(1)).getProjectId();
      } else {
        // export telemetry and verify resource attributes contain expected project ID
        OpenTelemetrySdk sdk = buildOpenTelemetrySdkWithExporter(mockOtlpGrpcSpanExporter);
        generateTestSpan(sdk);
        CompletableResultCode code = sdk.shutdown();
        CompletableResultCode joinResult = code.join(10, TimeUnit.SECONDS);
        assertThat(joinResult.isSuccess()).isTrue();

        assertThat(exportedSpans).hasSizeGreaterThan(0);
        for (SpanData spanData : exportedSpans) {
          assertThat(spanData.getResource().getAttributes().asMap())
              .containsEntry(
                  AttributeKey.stringKey(GCP_USER_PROJECT_ID_KEY),
                  testCase.getExpectedProjectIdInResource());
        }

        // verify whether getProjectId() was called based on whether fallback was needed
        if (shouldFallbackToCredentials) {
          Mockito.verify(mockedGoogleCredentials, Mockito.times(1)).getProjectId();
        } else {
          Mockito.verify(mockedGoogleCredentials, Mockito.never()).getProjectId();
        }
      }
    }
  }

  @ParameterizedTest
  @MethodSource("provideTargetSignalBehaviorTestCases")
  void testTargetSignalsBehavior(TargetSignalBehavior testCase) {
    // Set resource project system property
    System.setProperty(
        ConfigurableOption.GOOGLE_CLOUD_PROJECT.getSystemProperty(), DUMMY_GCP_RESOURCE_PROJECT_ID);
    // Prepare mocks
    // Prepare mocked credential
    prepareMockBehaviorForGoogleCredentials();

    // Prepare mocked span exporter
    OtlpGrpcSpanExporter mockOtlpGrpcSpanExporter = Mockito.mock(OtlpGrpcSpanExporter.class);
    OtlpGrpcSpanExporterBuilder spyOtlpGrpcSpanExporterBuilder =
        Mockito.spy(OtlpGrpcSpanExporter.builder());
    List<SpanData> exportedSpans = new ArrayList<>();
    configureGrpcMockSpanExporter(
        mockOtlpGrpcSpanExporter, spyOtlpGrpcSpanExporterBuilder, exportedSpans);
    configureGrpcMockSpanExporter(
        mockOtlpGrpcSpanExporter, spyOtlpGrpcSpanExporterBuilder, exportedSpans);

    // Prepare mocked metrics exporter
    OtlpGrpcMetricExporter mockOtlpGrpcMetricExporter = Mockito.mock(OtlpGrpcMetricExporter.class);
    OtlpGrpcMetricExporterBuilder otlpMetricExporterBuilder = OtlpGrpcMetricExporter.builder();
    OtlpGrpcMetricExporterBuilder spyOtlpGrpcMetricExporterBuilder =
        Mockito.spy(otlpMetricExporterBuilder);
    List<MetricData> exportedMetrics = new ArrayList<>();
    configureGrpcMockMetricExporter(
        mockOtlpGrpcMetricExporter, spyOtlpGrpcMetricExporterBuilder, exportedMetrics);

    // Prepare mocked log record exporter
    OtlpGrpcLogRecordExporter mockOtlpGrpcLogRecordExporter =
        Mockito.mock(OtlpGrpcLogRecordExporter.class);
    OtlpGrpcLogRecordExporterBuilder otlpLogRecordExporterBuilder =
        OtlpGrpcLogRecordExporter.builder();
    OtlpGrpcLogRecordExporterBuilder spyOtlpGrpcLogRecordExporterBuilder =
        Mockito.spy(otlpLogRecordExporterBuilder);
    List<LogRecordData> exportedLogRecords = new ArrayList<>();
    configureGrpcMockLogRecordExporter(
        mockOtlpGrpcLogRecordExporter, spyOtlpGrpcLogRecordExporterBuilder, exportedLogRecords);

    // configure environment according to test case
    System.setProperty(
        ConfigurableOption.GOOGLE_OTEL_AUTH_TARGET_SIGNALS.getSystemProperty(),
        testCase.getConfiguredTargetSignals());

    // Build Autoconfigured OpenTelemetry SDK using the mocks and send signals
    try (MockedStatic<GoogleCredentials> googleCredentialsMockedStatic =
        Mockito.mockStatic(GoogleCredentials.class)) {
      googleCredentialsMockedStatic
          .when(GoogleCredentials::getApplicationDefault)
          .thenReturn(mockedGoogleCredentials);

      OpenTelemetrySdk sdk =
          buildOpenTelemetrySdkWithExporter(
              mockOtlpGrpcSpanExporter,
              mockOtlpGrpcMetricExporter,
              mockOtlpGrpcLogRecordExporter,
              testCase.getUserSpecifiedOtelProperties());
      generateTestMetric(sdk);
      generateTestSpan(sdk);
      generateTestLogRecord(sdk);
      CompletableResultCode code = sdk.shutdown();
      CompletableResultCode joinResult = code.join(10, TimeUnit.SECONDS);
      assertThat(joinResult.isSuccess()).isTrue();

      // Check Traces modification conditions
      if (testCase.getExpectedIsTraceSignalModified()) {
        // If traces signal is expected to be modified, auth headers must be present
        Mockito.verify(spyOtlpGrpcSpanExporterBuilder, Mockito.times(1))
            .setHeaders(traceHeaderSupplierCaptor.capture());
        assertThat(traceHeaderSupplierCaptor.getValue().get().size()).isEqualTo(2);
        assertThat(authHeadersQuotaProjectIsPresent(traceHeaderSupplierCaptor.getValue().get()))
            .isTrue();
      } else {
        // If traces signals is not expected to be modified then no interaction with the builder
        // should be made
        Mockito.verifyNoInteractions(spyOtlpGrpcSpanExporterBuilder);
      }

      // Check Metric modification conditions
      if (testCase.getExpectedIsMetricsSignalModified()) {
        // If metrics signal is expected to be modified, auth headers must be present
        Mockito.verify(spyOtlpGrpcMetricExporterBuilder, Mockito.times(1))
            .setHeaders(metricHeaderSupplierCaptor.capture());
        assertThat(metricHeaderSupplierCaptor.getValue().get().size()).isEqualTo(2);
        assertThat(authHeadersQuotaProjectIsPresent(metricHeaderSupplierCaptor.getValue().get()))
            .isTrue();
      } else {
        // If metrics signals is not expected to be modified then no interaction with the builder
        // should be made
        Mockito.verifyNoInteractions(spyOtlpGrpcMetricExporterBuilder);
      }

      // Check Logs modification conditions
      if (testCase.getExpectedIsLogsSignalModified()) {
        // If logs signal is expected to be modified, auth headers must be present
        Mockito.verify(spyOtlpGrpcLogRecordExporterBuilder, Mockito.times(1))
            .setHeaders(logRecordHeaderSupplierCaptor.capture());
        assertThat(logRecordHeaderSupplierCaptor.getValue().get().size()).isEqualTo(2);
        assertThat(authHeadersQuotaProjectIsPresent(logRecordHeaderSupplierCaptor.getValue().get()))
            .isTrue();
      } else {
        // If logs signals is not expected to be modified then no interaction with the builder
        // should be made
        Mockito.verifyNoInteractions(spyOtlpGrpcLogRecordExporterBuilder);
      }
    }
  }

  /** Test cases specifying expected behavior for GOOGLE_OTEL_AUTH_TARGET_SIGNALS */
  private static Stream<Arguments> provideTargetSignalBehaviorTestCases() {
    return Stream.of(
        Arguments.of(
            TargetSignalBehavior.builder()
                .setConfiguredTargetSignals("traces")
                .setUserSpecifiedOtelProperties(defaultOtelPropertiesSpanExporter)
                .setExpectedIsMetricsSignalModified(false)
                .setExpectedIsTraceSignalModified(true)
                .setExpectedIsLogsSignalModified(false)
                .build()),
        Arguments.of(
            TargetSignalBehavior.builder()
                .setConfiguredTargetSignals("metrics")
                .setUserSpecifiedOtelProperties(defaultOtelPropertiesMetricExporter)
                .setExpectedIsMetricsSignalModified(true)
                .setExpectedIsTraceSignalModified(false)
                .setExpectedIsLogsSignalModified(false)
                .build()),
        Arguments.of(
            TargetSignalBehavior.builder()
                .setConfiguredTargetSignals("logs")
                .setUserSpecifiedOtelProperties(defaultOtelPropertiesLogRecordExporter)
                .setExpectedIsMetricsSignalModified(false)
                .setExpectedIsTraceSignalModified(false)
                .setExpectedIsLogsSignalModified(true)
                .build()),
        Arguments.of(
            TargetSignalBehavior.builder()
                .setConfiguredTargetSignals("all")
                .setUserSpecifiedOtelProperties(
                    ImmutableMap.of(
                        "otel.exporter.otlp.metrics.endpoint",
                        "https://localhost:4813/v1/metrics",
                        "otel.exporter.otlp.traces.endpoint",
                        "https://localhost:4813/v1/traces",
                        "otel.exporter.otlp.logs.endpoint",
                        "https://localhost:4813/v1/logs",
                        "otel.traces.exporter",
                        "otlp",
                        "otel.metrics.exporter",
                        "otlp",
                        "otel.logs.exporter",
                        "otlp"))
                .setExpectedIsMetricsSignalModified(true)
                .setExpectedIsTraceSignalModified(true)
                .setExpectedIsLogsSignalModified(true)
                .build()),
        Arguments.of(
            TargetSignalBehavior.builder()
                .setConfiguredTargetSignals("metrics, traces")
                .setUserSpecifiedOtelProperties(
                    ImmutableMap.of(
                        "otel.exporter.otlp.metrics.endpoint",
                        "https://localhost:4813/v1/metrics",
                        "otel.exporter.otlp.traces.endpoint",
                        "https://localhost:4813/v1/traces",
                        "otel.exporter.otlp.logs.endpoint",
                        "https://localhost:4813/v1/logs",
                        "otel.traces.exporter",
                        "otlp",
                        "otel.metrics.exporter",
                        "otlp",
                        "otel.logs.exporter",
                        "otlp"))
                .setExpectedIsMetricsSignalModified(true)
                .setExpectedIsTraceSignalModified(true)
                .setExpectedIsLogsSignalModified(false)
                .build()),
        Arguments.of(
            TargetSignalBehavior.builder()
                .setConfiguredTargetSignals("logs, traces")
                .setUserSpecifiedOtelProperties(
                    ImmutableMap.of(
                        "otel.exporter.otlp.metrics.endpoint",
                        "https://localhost:4813/v1/metrics",
                        "otel.exporter.otlp.traces.endpoint",
                        "https://localhost:4813/v1/traces",
                        "otel.exporter.otlp.logs.endpoint",
                        "https://localhost:4813/v1/logs",
                        "otel.traces.exporter",
                        "otlp",
                        "otel.metrics.exporter",
                        "otlp",
                        "otel.logs.exporter",
                        "otlp"))
                .setExpectedIsMetricsSignalModified(false)
                .setExpectedIsTraceSignalModified(true)
                .setExpectedIsLogsSignalModified(true)
                .build()),
        Arguments.of(
            TargetSignalBehavior.builder()
                .setConfiguredTargetSignals("metrics, logs")
                .setUserSpecifiedOtelProperties(
                    ImmutableMap.of(
                        "otel.exporter.otlp.metrics.endpoint",
                        "https://localhost:4813/v1/metrics",
                        "otel.exporter.otlp.traces.endpoint",
                        "https://localhost:4813/v1/traces",
                        "otel.exporter.otlp.logs.endpoint",
                        "https://localhost:4813/v1/logs",
                        "otel.traces.exporter",
                        "otlp",
                        "otel.metrics.exporter",
                        "otlp",
                        "otel.logs.exporter",
                        "otlp"))
                .setExpectedIsMetricsSignalModified(true)
                .setExpectedIsTraceSignalModified(false)
                .setExpectedIsLogsSignalModified(true)
                .build()),
        Arguments.of(
            TargetSignalBehavior.builder()
                .setConfiguredTargetSignals("")
                .setUserSpecifiedOtelProperties(
                    ImmutableMap.of(
                        "otel.exporter.otlp.metrics.endpoint",
                        "https://localhost:4813/v1/metrics",
                        "otel.exporter.otlp.traces.endpoint",
                        "https://localhost:4813/v1/traces",
                        "otel.exporter.otlp.logs.endpoint",
                        "https://localhost:4813/v1/logs",
                        "otel.traces.exporter",
                        "otlp",
                        "otel.metrics.exporter",
                        "otlp",
                        "otel.logs.exporter",
                        "otlp"))
                .setExpectedIsMetricsSignalModified(true)
                .setExpectedIsTraceSignalModified(true)
                .setExpectedIsLogsSignalModified(true)
                .build()),
        Arguments.of(
            TargetSignalBehavior.builder()
                .setConfiguredTargetSignals("all")
                .setUserSpecifiedOtelProperties(
                    ImmutableMap.of(
                        "otel.exporter.otlp.metrics.endpoint",
                        "https://localhost:4813/v1/metrics",
                        "otel.exporter.otlp.traces.endpoint",
                        "https://localhost:4813/v1/traces",
                        "otel.exporter.otlp.logs.endpoint",
                        "https://localhost:4813/v1/logs",
                        "otel.traces.exporter",
                        "none",
                        "otel.metrics.exporter",
                        "none",
                        "otel.logs.exporter",
                        "none"))
                .setExpectedIsMetricsSignalModified(false)
                .setExpectedIsTraceSignalModified(false)
                .setExpectedIsLogsSignalModified(false)
                .build()),
        Arguments.of(
            TargetSignalBehavior.builder()
                .setConfiguredTargetSignals("metric, trace, log")
                .setUserSpecifiedOtelProperties(
                    ImmutableMap.of(
                        "otel.exporter.otlp.metrics.endpoint",
                        "https://localhost:4813/v1/metrics",
                        "otel.exporter.otlp.traces.endpoint",
                        "https://localhost:4813/v1/traces",
                        "otel.exporter.otlp.logs.endpoint",
                        "https://localhost:4813/v1/logs",
                        "otel.traces.exporter",
                        "otlp",
                        "otel.metrics.exporter",
                        "otlp",
                        "otel.logs.exporter",
                        "otlp"))
                .setExpectedIsMetricsSignalModified(false)
                .setExpectedIsTraceSignalModified(false)
                .setExpectedIsLogsSignalModified(false)
                .build()),
        Arguments.of(
            TargetSignalBehavior.builder()
                .setConfiguredTargetSignals("metrics, trace")
                .setUserSpecifiedOtelProperties(
                    ImmutableMap.of(
                        "otel.exporter.otlp.metrics.endpoint",
                        "https://localhost:4813/v1/metrics",
                        "otel.exporter.otlp.traces.endpoint",
                        "https://localhost:4813/v1/traces",
                        "otel.exporter.otlp.logs.endpoint",
                        "https://localhost:4813/v1/logs",
                        "otel.traces.exporter",
                        "otlp",
                        "otel.metrics.exporter",
                        "otlp",
                        "otel.logs.exporter",
                        "otlp"))
                .setExpectedIsMetricsSignalModified(true)
                .setExpectedIsTraceSignalModified(false)
                .setExpectedIsLogsSignalModified(false)
                .build()),
        Arguments.of(
            TargetSignalBehavior.builder()
                .setConfiguredTargetSignals("none")
                .setUserSpecifiedOtelProperties(
                    ImmutableMap.of(
                        "otel.exporter.otlp.metrics.endpoint",
                        "https://localhost:4813/v1/metrics",
                        "otel.exporter.otlp.traces.endpoint",
                        "https://localhost:4813/v1/traces",
                        "otel.exporter.otlp.logs.endpoint",
                        "https://localhost:4813/v1/logs",
                        "otel.traces.exporter",
                        "otlp",
                        "otel.metrics.exporter",
                        "otlp",
                        "otel.logs.exporter",
                        "otlp"))
                .setExpectedIsMetricsSignalModified(false)
                .setExpectedIsTraceSignalModified(false)
                .setExpectedIsLogsSignalModified(false)
                .build()),
        Arguments.of(
            TargetSignalBehavior.builder()
                .setConfiguredTargetSignals("metrics, trace, none")
                .setUserSpecifiedOtelProperties(
                    ImmutableMap.of(
                        "otel.exporter.otlp.metrics.endpoint",
                        "https://localhost:4813/v1/metrics",
                        "otel.exporter.otlp.traces.endpoint",
                        "https://localhost:4813/v1/traces",
                        "otel.exporter.otlp.logs.endpoint",
                        "https://localhost:4813/v1/logs",
                        "otel.traces.exporter",
                        "otlp",
                        "otel.metrics.exporter",
                        "otlp",
                        "otel.logs.exporter",
                        "otlp"))
                .setExpectedIsMetricsSignalModified(false)
                .setExpectedIsTraceSignalModified(false)
                .setExpectedIsLogsSignalModified(false)
                .build()),
        Arguments.of(
            TargetSignalBehavior.builder()
                .setConfiguredTargetSignals("logs, none")
                .setUserSpecifiedOtelProperties(
                    ImmutableMap.of(
                        "otel.exporter.otlp.metrics.endpoint",
                        "https://localhost:4813/v1/metrics",
                        "otel.exporter.otlp.traces.endpoint",
                        "https://localhost:4813/v1/traces",
                        "otel.exporter.otlp.logs.endpoint",
                        "https://localhost:4813/v1/logs",
                        "otel.traces.exporter",
                        "otlp",
                        "otel.metrics.exporter",
                        "otlp",
                        "otel.logs.exporter",
                        "otlp"))
                .setExpectedIsMetricsSignalModified(false)
                .setExpectedIsTraceSignalModified(false)
                .setExpectedIsLogsSignalModified(false)
                .build()),
        Arguments.of(
            TargetSignalBehavior.builder()
                .setConfiguredTargetSignals("all, none")
                .setUserSpecifiedOtelProperties(
                    ImmutableMap.of(
                        "otel.exporter.otlp.metrics.endpoint",
                        "https://localhost:4813/v1/metrics",
                        "otel.exporter.otlp.traces.endpoint",
                        "https://localhost:4813/v1/traces",
                        "otel.exporter.otlp.logs.endpoint",
                        "https://localhost:4813/v1/logs",
                        "otel.traces.exporter",
                        "otlp",
                        "otel.metrics.exporter",
                        "otlp",
                        "otel.logs.exporter",
                        "otlp"))
                .setExpectedIsMetricsSignalModified(false)
                .setExpectedIsTraceSignalModified(false)
                .setExpectedIsLogsSignalModified(false)
                .build()),
        Arguments.of(
            TargetSignalBehavior.builder()
                .setConfiguredTargetSignals("metrics, none")
                .setUserSpecifiedOtelProperties(
                    ImmutableMap.of(
                        "otel.exporter.otlp.metrics.endpoint",
                        "https://localhost:4813/v1/metrics",
                        "otel.exporter.otlp.traces.endpoint",
                        "https://localhost:4813/v1/traces",
                        "otel.exporter.otlp.logs.endpoint",
                        "https://localhost:4813/v1/logs",
                        "otel.traces.exporter",
                        "otlp",
                        "otel.metrics.exporter",
                        "otlp",
                        "otel.logs.exporter",
                        "otlp"))
                .setExpectedIsMetricsSignalModified(false)
                .setExpectedIsTraceSignalModified(false)
                .setExpectedIsLogsSignalModified(false)
                .build()));
  }

  /**
   * Test cases specifying expected value for the project ID in the resource given the user input
   * and the current credentials state.
   *
   * <p>{@code null} for {@link ProjectIdTestBehavior#getUserSpecifiedProjectId()} indicates the
   * case of user not specifying the project ID.
   *
   * <p>{@code null} value for {@link ProjectIdTestBehavior#getCredentialsProjectId()} indicates
   * that the mocked credentials are not providing a project ID.
   *
   * <p>{@code true} for {@link ProjectIdTestBehavior#getExpectedToThrow()} indicates the
   * expectation that an exception should be thrown.
   */
  private static Stream<Arguments> provideProjectIdBehaviorTestCases() {
    return Stream.of(
        // User specified project ID takes precedence
        Arguments.of(
            ProjectIdTestBehavior.builder()
                .setUserSpecifiedProjectId(DUMMY_GCP_RESOURCE_PROJECT_ID)
                .setCredentialsProjectId("credentials-project-id")
                .setExpectedProjectIdInResource(DUMMY_GCP_RESOURCE_PROJECT_ID)
                .setExpectedToThrow(false)
                .build()),
        // If user specified project ID is empty, fallback to credentials.getProjectId()
        Arguments.of(
            ProjectIdTestBehavior.builder()
                .setUserSpecifiedProjectId("")
                .setCredentialsProjectId("credentials-project-id")
                .setExpectedProjectIdInResource("credentials-project-id")
                .setExpectedToThrow(false)
                .build()),
        // If user doesn't specify project ID, fallback to credentials.getProjectId()
        Arguments.of(
            ProjectIdTestBehavior.builder()
                .setUserSpecifiedProjectId(null)
                .setCredentialsProjectId("credentials-project-id")
                .setExpectedProjectIdInResource("credentials-project-id")
                .setExpectedToThrow(false)
                .build()),
        // If user doesn't specify and credentials.getProjectId() returns null, throw exception
        Arguments.of(
            ProjectIdTestBehavior.builder()
                .setUserSpecifiedProjectId(null)
                .setCredentialsProjectId(null)
                .setExpectedProjectIdInResource(null)
                .setExpectedToThrow(true)
                .build()),
        // If user specified project ID is empty and credentials.getProjectId() returns null, throw
        // exception
        Arguments.of(
            ProjectIdTestBehavior.builder()
                .setUserSpecifiedProjectId("")
                .setCredentialsProjectId(null)
                .setExpectedProjectIdInResource(null)
                .setExpectedToThrow(true)
                .build()),
        // If user specifies empty and credentials returns empty (edge case), throw exception
        Arguments.of(
            ProjectIdTestBehavior.builder()
                .setUserSpecifiedProjectId("")
                .setCredentialsProjectId("")
                .setExpectedProjectIdInResource(null)
                .setExpectedToThrow(true)
                .build()));
  }

  /**
   * Test cases specifying expected value for the user quota project header given the user input and
   * the current credentials state.
   *
   * <p>{@code null} for {@link QuotaProjectIdTestBehavior#getUserSpecifiedQuotaProjectId()}
   * indicates the case of user not specifying the quota project ID.
   *
   * <p>{@code null} value for {@link QuotaProjectIdTestBehavior#getExpectedQuotaProjectInHeader()}
   * indicates the expectation that the QUOTA_USER_PROJECT_HEADER should not be present in the
   * export headers.
   *
   * <p>{@code true} for {@link QuotaProjectIdTestBehavior#getIsQuotaProjectPresentInMetadata()}
   * indicates that the mocked credentials are configured to provide DUMMY_GCP_QUOTA_PROJECT_ID as
   * the quota project ID.
   */
  private static Stream<Arguments> provideQuotaBehaviorTestCases() {
    return Stream.of(
        // If quota project present in metadata, it will be used
        Arguments.of(
            QuotaProjectIdTestBehavior.builder()
                .setUserSpecifiedQuotaProjectId(DUMMY_GCP_QUOTA_PROJECT_ID)
                .setIsQuotaProjectPresentInMetadata(true)
                .setExpectedQuotaProjectInHeader(DUMMY_GCP_QUOTA_PROJECT_ID)
                .build()),
        Arguments.of(
            QuotaProjectIdTestBehavior.builder()
                .setUserSpecifiedQuotaProjectId("my-custom-quota-project-id")
                .setIsQuotaProjectPresentInMetadata(true)
                .setExpectedQuotaProjectInHeader(DUMMY_GCP_QUOTA_PROJECT_ID)
                .build()),
        // If quota project not present in request metadata, then user specified project is used
        Arguments.of(
            QuotaProjectIdTestBehavior.builder()
                .setUserSpecifiedQuotaProjectId(DUMMY_GCP_QUOTA_PROJECT_ID)
                .setIsQuotaProjectPresentInMetadata(false)
                .setExpectedQuotaProjectInHeader(DUMMY_GCP_QUOTA_PROJECT_ID)
                .build()),
        Arguments.of(
            QuotaProjectIdTestBehavior.builder()
                .setUserSpecifiedQuotaProjectId("my-custom-quota-project-id")
                .setIsQuotaProjectPresentInMetadata(false)
                .setExpectedQuotaProjectInHeader("my-custom-quota-project-id")
                .build()),
        // Testing for special edge case inputs
        // user-specified quota project is empty
        Arguments.of(
            QuotaProjectIdTestBehavior.builder()
                .setUserSpecifiedQuotaProjectId("") // user explicitly specifies empty
                .setIsQuotaProjectPresentInMetadata(true)
                .setExpectedQuotaProjectInHeader(DUMMY_GCP_QUOTA_PROJECT_ID)
                .build()),
        Arguments.of(
            QuotaProjectIdTestBehavior.builder()
                .setUserSpecifiedQuotaProjectId("")
                .setIsQuotaProjectPresentInMetadata(false)
                .setExpectedQuotaProjectInHeader(null)
                .build()),
        Arguments.of(
            QuotaProjectIdTestBehavior.builder()
                .setUserSpecifiedQuotaProjectId(null) // user omits specifying quota project
                .setIsQuotaProjectPresentInMetadata(true)
                .setExpectedQuotaProjectInHeader(DUMMY_GCP_QUOTA_PROJECT_ID)
                .build()),
        Arguments.of(
            QuotaProjectIdTestBehavior.builder()
                .setUserSpecifiedQuotaProjectId(null)
                .setIsQuotaProjectPresentInMetadata(false)
                .setExpectedQuotaProjectInHeader(null)
                .build()));
  }

  // Configure necessary behavior on the gRPC mock span exporters to work.
  // Mockito.lenient is used here because this method is used with parameterized tests where based
  // on certain inputs, certain stubbings may not be required.
  private static void configureGrpcMockSpanExporter(
      OtlpGrpcSpanExporter mockGrpcExporter,
      OtlpGrpcSpanExporterBuilder spyGrpcExporterBuilder,
      List<SpanData> exportedSpanContainer) {
    Mockito.lenient().when(spyGrpcExporterBuilder.build()).thenReturn(mockGrpcExporter);
    Mockito.lenient()
        .when(mockGrpcExporter.shutdown())
        .thenReturn(CompletableResultCode.ofSuccess());
    Mockito.lenient().when(mockGrpcExporter.toBuilder()).thenReturn(spyGrpcExporterBuilder);
    Mockito.lenient()
        .when(mockGrpcExporter.export(Mockito.anyCollection()))
        .thenAnswer(invocationOnMock -> {
          exportedSpanContainer.addAll(invocationOnMock.getArgument(0));
          return CompletableResultCode.ofSuccess();
        });
  }

  // Configure necessary behavior on the http mock metric exporters to work.
  private static void configureHttpMockMetricExporter(
      OtlpHttpMetricExporter mockOtlpHttpMetricExporter,
      OtlpHttpMetricExporterBuilder spyOtlpHttpMetricExporterBuilder,
      List<MetricData> exportedMetricContainer) {
    Mockito.when(spyOtlpHttpMetricExporterBuilder.build()).thenReturn(mockOtlpHttpMetricExporter);
    Mockito.when(mockOtlpHttpMetricExporter.shutdown())
        .thenReturn(CompletableResultCode.ofSuccess());
    Mockito.when(mockOtlpHttpMetricExporter.toBuilder())
        .thenReturn(spyOtlpHttpMetricExporterBuilder);
    Mockito.when(mockOtlpHttpMetricExporter.export(Mockito.anyCollection()))
        .thenAnswer(invocationOnMock -> {
          exportedMetricContainer.addAll(invocationOnMock.getArgument(0));
          return CompletableResultCode.ofSuccess();
        });
    // mock the get default aggregation and aggregation temporality - they're required for valid
    // metric collection.
    Mockito.when(mockOtlpHttpMetricExporter.getDefaultAggregation(Mockito.any()))
        .thenAnswer(
            (Answer<Aggregation>)
                invocationOnMock -> {
                  InstrumentType instrumentType = invocationOnMock.getArgument(0);
                  return OtlpHttpMetricExporter.getDefault().getDefaultAggregation(instrumentType);
                });
    Mockito.when(mockOtlpHttpMetricExporter.getAggregationTemporality(Mockito.any()))
        .thenAnswer(
            (Answer<AggregationTemporality>)
                invocationOnMock -> {
                  InstrumentType instrumentType = invocationOnMock.getArgument(0);
                  return OtlpHttpMetricExporter.getDefault()
                      .getAggregationTemporality(instrumentType);
                });
  }

  // Configure necessary behavior on the gRPC mock metrics exporters to work.
  // Mockito.lenient is used here because this method is used with parameterized tests where based
  // on certain inputs, certain stubbings may not be required.
  private static void configureGrpcMockMetricExporter(
      OtlpGrpcMetricExporter mockOtlpGrpcMetricExporter,
      OtlpGrpcMetricExporterBuilder spyOtlpGrpcMetricExporterBuilder,
      List<MetricData> exportedMetricContainer) {
    Mockito.lenient()
        .when(spyOtlpGrpcMetricExporterBuilder.build())
        .thenReturn(mockOtlpGrpcMetricExporter);
    Mockito.lenient()
        .when(mockOtlpGrpcMetricExporter.shutdown())
        .thenReturn(CompletableResultCode.ofSuccess());
    Mockito.lenient()
        .when(mockOtlpGrpcMetricExporter.toBuilder())
        .thenReturn(spyOtlpGrpcMetricExporterBuilder);
    Mockito.lenient()
        .when(mockOtlpGrpcMetricExporter.export(Mockito.anyCollection()))
        .thenAnswer(invocationOnMock -> {
          exportedMetricContainer.addAll(invocationOnMock.getArgument(0));
          return CompletableResultCode.ofSuccess();
        });
    // mock the get default aggregation and aggregation temporality - they're required for valid
    // metric collection.
    Mockito.lenient()
        .when(mockOtlpGrpcMetricExporter.getDefaultAggregation(Mockito.any()))
        .thenAnswer(
            (Answer<Aggregation>)
                invocationOnMock -> {
                  InstrumentType instrumentType = invocationOnMock.getArgument(0);
                  return OtlpGrpcMetricExporter.getDefault().getDefaultAggregation(instrumentType);
                });
    Mockito.lenient()
        .when(mockOtlpGrpcMetricExporter.getAggregationTemporality(Mockito.any()))
        .thenAnswer(
            (Answer<AggregationTemporality>)
                invocationOnMock -> {
                  InstrumentType instrumentType = invocationOnMock.getArgument(0);
                  return OtlpGrpcMetricExporter.getDefault()
                      .getAggregationTemporality(instrumentType);
                });
    Mockito.lenient()
        .when(mockOtlpGrpcMetricExporter.getMemoryMode())
        .thenReturn(MemoryMode.IMMUTABLE_DATA);
  }

  // Configure necessary behavior on the http mock log record exporters to work.
  private static void configureHttpMockLogRecordExporter(
      OtlpHttpLogRecordExporter mockOtlpHttpLogRecordExporter,
      OtlpHttpLogRecordExporterBuilder spyOtlpHttpLogRecordExporterBuilder,
      List<LogRecordData> exportedLogRecordContainer) {
    Mockito.when(spyOtlpHttpLogRecordExporterBuilder.build())
        .thenReturn(mockOtlpHttpLogRecordExporter);
    Mockito.when(mockOtlpHttpLogRecordExporter.shutdown())
        .thenReturn(CompletableResultCode.ofSuccess());
    Mockito.lenient()
        .when(mockOtlpHttpLogRecordExporter.flush())
        .thenReturn(CompletableResultCode.ofSuccess());
    Mockito.when(mockOtlpHttpLogRecordExporter.toBuilder())
        .thenReturn(spyOtlpHttpLogRecordExporterBuilder);
    Mockito.when(mockOtlpHttpLogRecordExporter.export(Mockito.anyCollection()))
        .thenAnswer(invocationOnMock -> {
          exportedLogRecordContainer.addAll(invocationOnMock.getArgument(0));
          return CompletableResultCode.ofSuccess();
        });
  }

  // Configure necessary behavior on the gRPC mock log record exporters to work.
  // Mockito.lenient is used here because this method is used with parameterized tests where based
  // on certain inputs, certain stubbings may not be required.
  private static void configureGrpcMockLogRecordExporter(
      OtlpGrpcLogRecordExporter mockOtlpGrpcLogRecordExporter,
      OtlpGrpcLogRecordExporterBuilder spyOtlpGrpcLogRecordExporterBuilder,
      List<LogRecordData> exportedLogRecordContainer) {
    Mockito.lenient()
        .when(spyOtlpGrpcLogRecordExporterBuilder.build())
        .thenReturn(mockOtlpGrpcLogRecordExporter);
    Mockito.lenient()
        .when(mockOtlpGrpcLogRecordExporter.shutdown())
        .thenReturn(CompletableResultCode.ofSuccess());
    Mockito.lenient()
        .when(mockOtlpGrpcLogRecordExporter.flush())
        .thenReturn(CompletableResultCode.ofSuccess());
    Mockito.lenient()
        .when(mockOtlpGrpcLogRecordExporter.toBuilder())
        .thenReturn(spyOtlpGrpcLogRecordExporterBuilder);
    Mockito.lenient()
        .when(mockOtlpGrpcLogRecordExporter.export(Mockito.anyCollection()))
        .thenAnswer(invocationOnMock -> {
          exportedLogRecordContainer.addAll(invocationOnMock.getArgument(0));
          return CompletableResultCode.ofSuccess();
        });
  }

  @AutoValue
  abstract static class ProjectIdTestBehavior {
    // A null user specified project ID represents the use case where user omits specifying it
    @Nullable
    abstract String getUserSpecifiedProjectId();

    // The project ID that credentials.getProjectId() returns (can be null)
    @Nullable
    abstract String getCredentialsProjectId();

    // The expected project ID in the resource attributes (null if exception expected)
    @Nullable
    abstract String getExpectedProjectIdInResource();

    // Whether an exception is expected to be thrown
    abstract boolean getExpectedToThrow();

    static Builder builder() {
      return new AutoValue_GcpAuthAutoConfigurationCustomizerProviderTest_ProjectIdTestBehavior
          .Builder();
    }

    @AutoValue.Builder
    abstract static class Builder {
      abstract Builder setUserSpecifiedProjectId(String projectId);

      abstract Builder setCredentialsProjectId(String projectId);

      abstract Builder setExpectedProjectIdInResource(String projectId);

      abstract Builder setExpectedToThrow(boolean expectedToThrow);

      abstract ProjectIdTestBehavior build();
    }
  }

  @AutoValue
  abstract static class QuotaProjectIdTestBehavior {
    // A null user specified quota represents the use case where user omits specifying quota
    @Nullable
    abstract String getUserSpecifiedQuotaProjectId();

    abstract boolean getIsQuotaProjectPresentInMetadata();

    // If expected quota project in header is null, the header entry should not be present in export
    @Nullable
    abstract String getExpectedQuotaProjectInHeader();

    static Builder builder() {
      return new AutoValue_GcpAuthAutoConfigurationCustomizerProviderTest_QuotaProjectIdTestBehavior
          .Builder();
    }

    @AutoValue.Builder
    abstract static class Builder {
      abstract Builder setUserSpecifiedQuotaProjectId(String quotaProjectId);

      abstract Builder setIsQuotaProjectPresentInMetadata(boolean quotaProjectPresentInMetadata);

      /**
       * Sets the expected quota project header value for the test case. A null value is allowed,
       * and it indicates that the header should not be present in the export request.
       *
       * @param expectedQuotaProjectInHeader the expected header value to match in the export
       *     headers.
       */
      abstract Builder setExpectedQuotaProjectInHeader(String expectedQuotaProjectInHeader);

      abstract QuotaProjectIdTestBehavior build();
    }
  }

  @AutoValue
  abstract static class TargetSignalBehavior {
    @Nonnull
    abstract String getConfiguredTargetSignals();

    @Nonnull
    abstract ImmutableMap<String, String> getUserSpecifiedOtelProperties();

    abstract boolean getExpectedIsTraceSignalModified();

    abstract boolean getExpectedIsMetricsSignalModified();

    abstract boolean getExpectedIsLogsSignalModified();

    static Builder builder() {
      return new AutoValue_GcpAuthAutoConfigurationCustomizerProviderTest_TargetSignalBehavior
          .Builder();
    }

    @AutoValue.Builder
    abstract static class Builder {
      abstract Builder setConfiguredTargetSignals(String targetSignals);

      abstract Builder setUserSpecifiedOtelProperties(Map<String, String> oTelProperties);

      // Set whether the combination of specified OTel properties and configured target signals
      // should lead to modification of the OTLP trace exporters.
      abstract Builder setExpectedIsTraceSignalModified(boolean expectedModified);

      // Set whether the combination of specified OTel properties and configured target signals
      // should lead to modification of the OTLP metrics exporters.
      abstract Builder setExpectedIsMetricsSignalModified(boolean expectedModified);

      // Set whether the combination of specified OTel properties and configured target signals
      // should lead to modification of the OTLP log record exporters.
      abstract Builder setExpectedIsLogsSignalModified(boolean expectedModified);

      abstract TargetSignalBehavior build();
    }
  }

  @SuppressWarnings("CannotMockMethod")
  @Test
  @ClearSystemProperty(key = "google.cloud.project")
  @SetSystemProperty(key = "google.otel.auth.target.signals", value = "traces")
  void testScopedCredentialsAreUsedForAccessTokenPath() throws IOException {
    GoogleCredentials scopedCredentials = Mockito.mock(GoogleCredentials.class);
    Mockito.when(mockedGoogleCredentials.createScopedRequired()).thenReturn(true);
    Mockito.when(
            mockedGoogleCredentials.createScoped(
                Collections.singletonList("https://www.googleapis.com/auth/trace.append")))
        .thenReturn(scopedCredentials);
    Mockito.when(scopedCredentials.getProjectId()).thenReturn("scoped-resource-project");
    Mockito.when(scopedCredentials.getRequestMetadata())
        .thenReturn(
            ImmutableMap.of(
                "Authorization", Collections.singletonList("Bearer scoped-access-token")));

    OtlpHttpSpanExporter mockOtlpHttpSpanExporter = mock(OtlpHttpSpanExporter.class);
    OtlpHttpSpanExporterBuilder spyOtlpHttpSpanExporterBuilder =
        Mockito.spy(OtlpHttpSpanExporter.builder());
    when(spyOtlpHttpSpanExporterBuilder.build()).thenReturn(mockOtlpHttpSpanExporter);
    when(mockOtlpHttpSpanExporter.shutdown()).thenReturn(CompletableResultCode.ofSuccess());
    when(mockOtlpHttpSpanExporter.export(any())).thenReturn(CompletableResultCode.ofSuccess());
    Mockito.when(mockOtlpHttpSpanExporter.toBuilder()).thenReturn(spyOtlpHttpSpanExporterBuilder);

    try (MockedStatic<GoogleCredentials> googleCredentialsMockedStatic =
        Mockito.mockStatic(GoogleCredentials.class)) {
      googleCredentialsMockedStatic
          .when(GoogleCredentials::getApplicationDefault)
          .thenReturn(mockedGoogleCredentials);

      OpenTelemetrySdk sdk = buildOpenTelemetrySdkWithExporter(mockOtlpHttpSpanExporter);
      generateTestSpan(sdk);
      assertThat(sdk.shutdown().join(10, TimeUnit.SECONDS).isSuccess()).isTrue();

      Mockito.verify(mockOtlpHttpSpanExporter, Mockito.times(1)).toBuilder();
      Mockito.verify(spyOtlpHttpSpanExporterBuilder, Mockito.times(1))
          .setHeaders(traceHeaderSupplierCaptor.capture());
      assertThat(traceHeaderSupplierCaptor.getValue().get())
          .containsEntry("Authorization", "Bearer scoped-access-token");
      Mockito.verify(mockedGoogleCredentials)
          .createScoped(Collections.singletonList("https://www.googleapis.com/auth/trace.append"));
      Mockito.verify(mockedGoogleCredentials, Mockito.never()).getRequestMetadata();
      Mockito.verify(mockedGoogleCredentials, Mockito.never()).getProjectId();
      Mockito.verify(scopedCredentials).getProjectId();
      Mockito.verify(scopedCredentials, Mockito.atLeastOnce()).getRequestMetadata();
    }
  }

  @SuppressWarnings("CannotMockMethod")
  @Test
  @SetSystemProperty(key = "google.auth.token.type", value = "id_token")
  @SetSystemProperty(key = "google.auth.id.token.audience", value = "https://otelcol.example.com")
  @SetSystemProperty(key = "google.otel.auth.target.signals", value = "traces")
  void testTraceCustomizerOtlpHttpWithIdToken() throws IOException {
    String fakeIdToken = craftFakeIdToken();
    ServiceAccountCredentials mockServiceAccountCredentials =
        Mockito.mock(ServiceAccountCredentials.class);
    Mockito.lenient().when(mockServiceAccountCredentials.createScopedRequired()).thenReturn(true);
    Mockito.when(
            mockServiceAccountCredentials.idTokenWithAudience(
                Mockito.eq("https://otelcol.example.com"),
                Mockito.argThat(options -> options.contains(IdTokenProvider.Option.INCLUDE_EMAIL))))
        .thenReturn(IdToken.create(fakeIdToken));

    OtlpHttpSpanExporter mockOtlpHttpSpanExporter = mock(OtlpHttpSpanExporter.class);
    OtlpHttpSpanExporterBuilder spyOtlpHttpSpanExporterBuilder =
        Mockito.spy(OtlpHttpSpanExporter.builder());
    when(spyOtlpHttpSpanExporterBuilder.build()).thenReturn(mockOtlpHttpSpanExporter);
    when(mockOtlpHttpSpanExporter.shutdown()).thenReturn(CompletableResultCode.ofSuccess());
    List<SpanData> exportedSpans = new ArrayList<>();
    when(mockOtlpHttpSpanExporter.export(any()))
        .thenAnswer(invocationOnMock -> {
          exportedSpans.addAll(invocationOnMock.getArgument(0));
          return CompletableResultCode.ofSuccess();
        });
    Mockito.when(mockOtlpHttpSpanExporter.toBuilder()).thenReturn(spyOtlpHttpSpanExporterBuilder);

    try (MockedStatic<GoogleCredentials> googleCredentialsMockedStatic =
        Mockito.mockStatic(GoogleCredentials.class)) {
      googleCredentialsMockedStatic
          .when(GoogleCredentials::getApplicationDefault)
          .thenReturn(mockServiceAccountCredentials);

      OpenTelemetrySdk sdk = buildOpenTelemetrySdkWithExporter(mockOtlpHttpSpanExporter);
      generateTestSpan(sdk);
      CompletableResultCode code = sdk.shutdown();
      CompletableResultCode joinResult = code.join(10, TimeUnit.SECONDS);
      assertThat(joinResult.isSuccess()).isTrue();

      Mockito.verify(mockOtlpHttpSpanExporter, Mockito.times(1)).toBuilder();
      Mockito.verify(spyOtlpHttpSpanExporterBuilder, Mockito.times(1))
          .setHeaders(traceHeaderSupplierCaptor.capture());
      Map<String, String> headers = traceHeaderSupplierCaptor.getValue().get();
      assertThat(headers)
          .containsEntry("Authorization", "Bearer " + fakeIdToken)
          .doesNotContainKey(QUOTA_USER_PROJECT_HEADER);
      Mockito.verify(mockServiceAccountCredentials, Mockito.never()).createScoped(anyList());
      Mockito.verify(mockServiceAccountCredentials, Mockito.never()).createScopedRequired();

      Mockito.verify(mockOtlpHttpSpanExporter, Mockito.atLeast(1)).export(Mockito.anyCollection());

      // The gcp.project_id resource attribute is not added in id_token mode and the
      // GOOGLE_CLOUD_PROJECT option is not required.
      assertThat(exportedSpans)
          .hasSizeGreaterThan(0)
          .allSatisfy(spanData ->
              assertThat(spanData.getResource().getAttributes().asMap())
                  .doesNotContainKey(AttributeKey.stringKey(GCP_USER_PROJECT_ID_KEY)));
    }
  }

  @Test
  @SetSystemProperty(key = "google.auth.token.type", value = "id_token")
  @SetSystemProperty(key = "google.otel.auth.target.signals", value = "traces")
  @ClearSystemProperty(key = "google.auth.id.token.audience")
  void testIdTokenWithoutAudienceFallsBackToAccessToken() throws IOException {
    assertConfiguredCredentialsForTraceFallbackToAccessToken(true);
  }

  @Test
  @SetSystemProperty(key = "google.auth.token.type", value = "id_token")
  @SetSystemProperty(key = "google.auth.id.token.audience", value = "https://otelcol.example.com")
  @SetSystemProperty(key = "google.otel.auth.target.signals", value = "traces")
  void testIdTokenWithNonIdTokenProviderCredentialsFallsBackToAccessToken() throws IOException {
    // The mocked GoogleCredentials does not implement IdTokenProvider.
    assertConfiguredCredentialsForTraceFallbackToAccessToken(true);
  }

  @Test
  @SetSystemProperty(key = "google.auth.token.type", value = "unsupported_token")
  @SetSystemProperty(key = "google.otel.auth.target.signals", value = "traces")
  @SetSystemProperty(key = "google.cloud.project", value = "test-gcp-project")
  void testUnsupportedTokenTypeFallsBackToAccessToken() throws IOException {
    assertConfiguredCredentialsForTraceFallbackToAccessToken(false);
  }

  // Asserts credentials used on the trace exporter for a token-type fallback: unmodified ADC for
  // misconfigured id_token, scoped ADC for an unsupported token type.
  @SuppressWarnings("CannotMockMethod")
  private void assertConfiguredCredentialsForTraceFallbackToAccessToken(
      boolean expectUnmodifiedCredentials) throws IOException {
    Mockito.lenient().when(mockedGoogleCredentials.createScopedRequired()).thenReturn(true);
    GoogleCredentials expectedCredentials = mockedGoogleCredentials;
    if (!expectUnmodifiedCredentials) {
      expectedCredentials = Mockito.mock(GoogleCredentials.class);
      Mockito.when(
              mockedGoogleCredentials.createScoped(
                  Collections.singletonList("https://www.googleapis.com/auth/trace.append")))
          .thenReturn(expectedCredentials);
    }
    AccessToken fakeAccessToken = new AccessToken("fake-access-token", Date.from(Instant.now()));
    Mockito.when(expectedCredentials.getRequestMetadata())
        .thenReturn(
            ImmutableMap.of(
                "Authorization",
                Collections.singletonList("Bearer " + fakeAccessToken.getTokenValue())));

    OtlpHttpSpanExporter mockOtlpHttpSpanExporter = mock(OtlpHttpSpanExporter.class);
    OtlpHttpSpanExporterBuilder spyOtlpHttpSpanExporterBuilder =
        Mockito.spy(OtlpHttpSpanExporter.builder());
    when(spyOtlpHttpSpanExporterBuilder.build()).thenReturn(mockOtlpHttpSpanExporter);
    when(mockOtlpHttpSpanExporter.shutdown()).thenReturn(CompletableResultCode.ofSuccess());
    when(mockOtlpHttpSpanExporter.export(any())).thenReturn(CompletableResultCode.ofSuccess());
    Mockito.when(mockOtlpHttpSpanExporter.toBuilder()).thenReturn(spyOtlpHttpSpanExporterBuilder);

    try (MockedStatic<GoogleCredentials> googleCredentialsMockedStatic =
        Mockito.mockStatic(GoogleCredentials.class)) {
      googleCredentialsMockedStatic
          .when(GoogleCredentials::getApplicationDefault)
          .thenReturn(mockedGoogleCredentials);

      OpenTelemetrySdk sdk = buildOpenTelemetrySdkWithExporter(mockOtlpHttpSpanExporter);
      generateTestSpan(sdk);
      CompletableResultCode joinResult = sdk.shutdown().join(10, TimeUnit.SECONDS);
      assertThat(joinResult.isSuccess()).isTrue();

      Mockito.verify(spyOtlpHttpSpanExporterBuilder, Mockito.times(1))
          .setHeaders(traceHeaderSupplierCaptor.capture());
      Map<String, String> headers = traceHeaderSupplierCaptor.getValue().get();
      assertThat(headers).containsEntry("Authorization", "Bearer fake-access-token");
      if (expectUnmodifiedCredentials) {
        Mockito.verify(mockedGoogleCredentials, Mockito.never()).createScoped(anyList());
        Mockito.verify(mockedGoogleCredentials, Mockito.never()).createScopedRequired();
      } else {
        Mockito.verify(mockedGoogleCredentials)
            .createScoped(
                Collections.singletonList("https://www.googleapis.com/auth/trace.append"));
        Mockito.verify(mockedGoogleCredentials, Mockito.never()).getRequestMetadata();
        Mockito.verify(expectedCredentials, Mockito.atLeastOnce()).getRequestMetadata();
      }
    }
  }

  // Crafts a syntactically valid, unsigned JWT with a far-future expiration so that it can be
  // parsed by IdToken.create().
  private static String craftFakeIdToken() {
    Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
    String header =
        encoder.encodeToString(
            "{\"alg\":\"RS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
    String payload =
        encoder.encodeToString(
            "{\"aud\":\"https://otelcol.example.com\",\"exp\":4102444800,\"iat\":1700000000}"
                .getBytes(StandardCharsets.UTF_8));
    String signature = encoder.encodeToString("signature".getBytes(StandardCharsets.UTF_8));
    return header + "." + payload + "." + signature;
  }

  // Mockito.lenient is used here because this method is used with parameterized tests where based
  private void prepareMockBehaviorForGoogleCredentials() {
    AccessToken fakeAccessToken = new AccessToken("fake", Date.from(Instant.now()));
    try {
      Mockito.lenient()
          .when(mockedGoogleCredentials.getRequestMetadata())
          .thenReturn(
              ImmutableMap.of(
                  "Authorization",
                  Collections.singletonList("Bearer " + fakeAccessToken.getTokenValue()),
                  QUOTA_USER_PROJECT_HEADER,
                  Collections.singletonList(DUMMY_GCP_QUOTA_PROJECT_ID)));
    } catch (IOException e) {
      throw new RuntimeException(e);
    }
  }

  private OpenTelemetrySdk buildOpenTelemetrySdkWithExporter(SpanExporter spanExporter) {
    return buildOpenTelemetrySdkWithExporter(
        spanExporter,
        OtlpHttpMetricExporter.getDefault(),
        OtlpHttpLogRecordExporter.getDefault(),
        defaultOtelPropertiesSpanExporter);
  }

  @SuppressWarnings("UnusedMethod")
  private OpenTelemetrySdk buildOpenTelemetrySdkWithExporter(
      SpanExporter spanExporter, ImmutableMap<String, String> customOTelProperties) {
    return buildOpenTelemetrySdkWithExporter(
        spanExporter,
        OtlpHttpMetricExporter.getDefault(),
        OtlpHttpLogRecordExporter.getDefault(),
        customOTelProperties);
  }

  private OpenTelemetrySdk buildOpenTelemetrySdkWithExporter(MetricExporter metricExporter) {
    return buildOpenTelemetrySdkWithExporter(
        OtlpHttpSpanExporter.getDefault(),
        metricExporter,
        OtlpHttpLogRecordExporter.getDefault(),
        defaultOtelPropertiesMetricExporter);
  }

  @SuppressWarnings("UnusedMethod")
  private OpenTelemetrySdk buildOpenTelemetrySdkWithExporter(
      MetricExporter metricExporter, ImmutableMap<String, String> customOtelProperties) {
    return buildOpenTelemetrySdkWithExporter(
        OtlpHttpSpanExporter.getDefault(),
        metricExporter,
        OtlpHttpLogRecordExporter.getDefault(),
        customOtelProperties);
  }

  private OpenTelemetrySdk buildOpenTelemetrySdkWithExporter(LogRecordExporter logRecordExporter) {
    return buildOpenTelemetrySdkWithExporter(
        OtlpHttpSpanExporter.getDefault(),
        OtlpHttpMetricExporter.getDefault(),
        logRecordExporter,
        defaultOtelPropertiesLogRecordExporter);
  }

  @SuppressWarnings("UnusedMethod")
  private OpenTelemetrySdk buildOpenTelemetrySdkWithExporter(
      LogRecordExporter logRecordExporter, ImmutableMap<String, String> customOtelProperties) {
    return buildOpenTelemetrySdkWithExporter(
        OtlpHttpSpanExporter.getDefault(),
        OtlpHttpMetricExporter.getDefault(),
        logRecordExporter,
        customOtelProperties);
  }

  private OpenTelemetrySdk buildOpenTelemetrySdkWithExporter(
      SpanExporter spanExporter,
      MetricExporter metricExporter,
      LogRecordExporter logRecordExporter,
      ImmutableMap<String, String> customOtelProperties) {
    SpiHelper spiHelper =
        SpiHelper.create(GcpAuthAutoConfigurationCustomizerProviderTest.class.getClassLoader());
    AutoConfiguredOpenTelemetrySdkBuilder builder =
        AutoConfiguredOpenTelemetrySdk.builder()
            .addPropertiesSupplier(() -> customOtelProperties)
            .setComponentLoader(
                new ComponentLoader() {
                  @Override
                  public <T> List<T> load(Class<T> spiClass) {
                    if (spiClass == ConfigurableSpanExporterProvider.class) {
                      return Collections.singletonList(
                          spiClass.cast(
                              new ConfigurableSpanExporterProvider() {
                                @Override
                                public SpanExporter createExporter(
                                    ConfigProperties configProperties) {
                                  return spanExporter;
                                }

                                @Override
                                public String getName() {
                                  return "otlp";
                                }
                              }));
                    }
                    if (spiClass == ConfigurableMetricExporterProvider.class) {
                      return Collections.singletonList(
                          spiClass.cast(
                              new ConfigurableMetricExporterProvider() {
                                @Override
                                public MetricExporter createExporter(
                                    ConfigProperties configProperties) {
                                  return metricExporter;
                                }

                                @Override
                                public String getName() {
                                  return "otlp";
                                }
                              }));
                    }
                    if (spiClass == ConfigurableLogRecordExporterProvider.class) {
                      return Collections.singletonList(
                          spiClass.cast(
                              new ConfigurableLogRecordExporterProvider() {
                                @Override
                                public LogRecordExporter createExporter(
                                    ConfigProperties configProperties) {
                                  return logRecordExporter;
                                }

                                @Override
                                public String getName() {
                                  return "otlp";
                                }
                              }));
                    }
                    return spiHelper.load(spiClass);
                  }
                });

    return builder.build().getOpenTelemetrySdk();
  }

  private static boolean authHeadersQuotaProjectIsPresent(Map<String, String> headers) {
    Set<Entry<String, String>> headerEntrySet = headers.entrySet();
    return headerEntrySet.contains(
            new SimpleEntry<>(
                QUOTA_USER_PROJECT_HEADER,
                GcpAuthAutoConfigurationCustomizerProviderTest.DUMMY_GCP_QUOTA_PROJECT_ID))
        && headerEntrySet.contains(new SimpleEntry<>("Authorization", "Bearer fake"));
  }

  private static void generateTestSpan(OpenTelemetrySdk openTelemetrySdk) {
    Span span = openTelemetrySdk.getTracer("test").spanBuilder("sample").startSpan();
    try (Scope ignored = span.makeCurrent()) {
      span.setAttribute("work_loop", WORK_LOOP_VALUE);
    } finally {
      span.end();
    }
  }

  private static void generateTestMetric(OpenTelemetrySdk openTelemetrySdk) {
    LongCounter longCounter =
        openTelemetrySdk
            .getMeter("test")
            .counterBuilder("sample")
            .setDescription("sample counter")
            .setUnit("1")
            .build();
    long randomValue = TEST_RANDOM.nextInt(1000);
    longCounter.add(randomValue, Attributes.of(AttributeKey.longKey("work_loop"), WORK_LOOP_VALUE));
  }

  private static void generateTestLogRecord(OpenTelemetrySdk openTelemetrySdk) {
    openTelemetrySdk
        .getSdkLoggerProvider()
        .get("test")
        .logRecordBuilder()
        .setBody("sample log record")
        .setAllAttributes(Attributes.of(AttributeKey.longKey("work_loop"), WORK_LOOP_VALUE))
        .emit();
  }
}
