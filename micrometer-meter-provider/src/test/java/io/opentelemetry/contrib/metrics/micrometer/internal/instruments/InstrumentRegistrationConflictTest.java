/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.contrib.metrics.micrometer.internal.instruments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.DoubleGauge;
import io.opentelemetry.api.metrics.DoubleHistogram;
import io.opentelemetry.api.metrics.LongCounter;
import io.opentelemetry.api.metrics.LongUpDownCounter;
import io.opentelemetry.contrib.metrics.micrometer.TestCallbackRegistrar;
import io.opentelemetry.contrib.metrics.micrometer.internal.Constants;
import io.opentelemetry.contrib.metrics.micrometer.internal.state.MeterProviderSharedState;
import io.opentelemetry.contrib.metrics.micrometer.internal.state.MeterSharedState;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests that recording a measurement does not throw when a meter of a different type is already
 * registered with the same name and tags, and that measurements are recorded again once the
 * conflicting meter is removed from the registry.
 */
class InstrumentRegistrationConflictTest {

  private static final String NAME = "instrument";

  private static final Attributes ATTRIBUTES = Attributes.builder().put("key", "value").build();
  private static final Attributes OTHER_ATTRIBUTES =
      Attributes.builder().put("key", "other").build();

  private static final Tags SCOPE_TAGS =
      Tags.of(
          Constants.OTEL_INSTRUMENTATION_NAME,
          "meter",
          Constants.OTEL_INSTRUMENTATION_VERSION,
          "1.0");

  SimpleMeterRegistry meterRegistry;

  List<Runnable> callbacks;

  TestCallbackRegistrar callbackRegistrar;

  MeterProviderSharedState meterProviderSharedState;

  MeterSharedState meterSharedState;

  @BeforeEach
  void setUp() {
    meterRegistry = new SimpleMeterRegistry();
    callbacks = new ArrayList<>();
    callbackRegistrar = new TestCallbackRegistrar(callbacks);
    meterProviderSharedState = new MeterProviderSharedState(() -> meterRegistry, callbackRegistrar);
    meterSharedState = new MeterSharedState(meterProviderSharedState, "meter", "1.0", null);
  }

  @Test
  void counterBlockedByGauge() {
    Gauge blocking = registerGauge();
    LongCounter underTest = MicrometerLongCounter.builder(meterSharedState, NAME).build();

    assertThatCode(() -> underTest.add(10)).doesNotThrowAnyException();
    assertThatCode(() -> underTest.add(10)).doesNotThrowAnyException();

    // the conflicting gauge is left untouched and the measurement is dropped
    assertThat(meterRegistry.getMeters()).containsExactly(blocking);
    assertThat(blocking.value()).isEqualTo(42.0);
  }

  @Test
  void counterRecoversAfterConflictingGaugeIsRemoved() {
    Gauge blocking = registerGauge();
    LongCounter underTest = MicrometerLongCounter.builder(meterSharedState, NAME).build();
    underTest.add(10);

    meterRegistry.remove(blocking);
    underTest.add(10);

    Counter counter = meterRegistry.find(NAME).counter();
    assertThat(counter).isNotNull();
    assertThat(counter.count()).isEqualTo(10.0);
  }

  @Test
  void observableCounterBlockedByGauge() {
    Gauge blocking = registerGauge();
    AtomicLong value = new AtomicLong(10);
    MicrometerLongCounter.builder(meterSharedState, NAME)
        .buildWithCallback(measurement -> measurement.record(value.get()));

    assertThatCode(callbackRegistrar::run).doesNotThrowAnyException();

    assertThat(meterRegistry.getMeters()).containsExactly(blocking);
    assertThat(blocking.value()).isEqualTo(42.0);
  }

  @Test
  void observableCounterRecoversAfterConflictingGaugeIsRemoved() {
    Gauge blocking = registerGauge();
    AtomicLong value = new AtomicLong(10);
    MicrometerLongCounter.builder(meterSharedState, NAME)
        .buildWithCallback(measurement -> measurement.record(value.get()));
    callbackRegistrar.run();

    meterRegistry.remove(blocking);
    value.set(20);
    callbackRegistrar.run();

    FunctionCounter counter = meterRegistry.find(NAME).functionCounter();
    assertThat(counter).isNotNull();
    assertThat(counter.count()).isEqualTo(20.0);
  }

  @Test
  void histogramBlockedByCounter() {
    Counter blocking = registerCounter();
    DoubleHistogram underTest = MicrometerDoubleHistogram.builder(meterSharedState, NAME).build();

    assertThatCode(() -> underTest.record(10)).doesNotThrowAnyException();
    assertThatCode(() -> underTest.record(10)).doesNotThrowAnyException();

    assertThat(meterRegistry.getMeters()).containsExactly(blocking);
    assertThat(blocking.count()).isZero();
  }

  @Test
  void histogramRecoversAfterConflictingCounterIsRemoved() {
    Counter blocking = registerCounter();
    DoubleHistogram underTest = MicrometerDoubleHistogram.builder(meterSharedState, NAME).build();
    underTest.record(10);

    meterRegistry.remove(blocking);
    underTest.record(10);

    DistributionSummary summary = meterRegistry.find(NAME).summary();
    assertThat(summary).isNotNull();
    assertThat(summary.count()).isEqualTo(1);
    assertThat(summary.totalAmount()).isEqualTo(10.0);
  }

  @Test
  void gaugeBlockedByCounter() {
    Counter blocking = registerCounter();
    DoubleGauge underTest = MicrometerDoubleGauge.builder(meterSharedState, NAME).build();

    assertThatCode(() -> underTest.set(10)).doesNotThrowAnyException();
    assertThatCode(() -> underTest.set(10)).doesNotThrowAnyException();

    assertThat(meterRegistry.getMeters()).containsExactly(blocking);
    assertThat(blocking.count()).isZero();
  }

  @Test
  void gaugeRecoversAfterConflictingCounterIsRemoved() {
    Counter blocking = registerCounter();
    DoubleGauge underTest = MicrometerDoubleGauge.builder(meterSharedState, NAME).build();
    underTest.set(10);

    meterRegistry.remove(blocking);
    underTest.set(10);

    Gauge gauge = meterRegistry.find(NAME).gauge();
    assertThat(gauge).isNotNull();
    assertThat(gauge.value()).isEqualTo(10.0);
  }

  @Test
  void upDownCounterBlockedByCounter() {
    Counter blocking = registerCounter();
    LongUpDownCounter underTest =
        MicrometerLongUpDownCounter.builder(meterSharedState, NAME).build();

    assertThatCode(() -> underTest.add(10)).doesNotThrowAnyException();
    assertThatCode(() -> underTest.add(10)).doesNotThrowAnyException();

    assertThat(meterRegistry.getMeters()).containsExactly(blocking);
    assertThat(blocking.count()).isZero();
  }

  @Test
  void upDownCounterRecoversAfterConflictingCounterIsRemoved() {
    Counter blocking = registerCounter();
    LongUpDownCounter underTest =
        MicrometerLongUpDownCounter.builder(meterSharedState, NAME).build();
    underTest.add(10);

    meterRegistry.remove(blocking);
    underTest.add(10);

    Gauge gauge = meterRegistry.find(NAME).gauge();
    assertThat(gauge).isNotNull();
    assertThat(gauge.value()).isEqualTo(10.0);
  }

  @Test
  void observableUpDownCounterBlockedByCounter() {
    Counter blocking = registerCounter();
    MicrometerLongUpDownCounter.builder(meterSharedState, NAME)
        .buildWithCallback(measurement -> measurement.record(10));

    assertThatCode(callbackRegistrar::run).doesNotThrowAnyException();

    assertThat(meterRegistry.getMeters()).containsExactly(blocking);
    assertThat(blocking.count()).isZero();
  }

  @Test
  void observableUpDownCounterRecoversAfterConflictingCounterIsRemoved() {
    Counter blocking = registerCounter();
    AtomicLong value = new AtomicLong(10);
    MicrometerLongUpDownCounter.builder(meterSharedState, NAME)
        .buildWithCallback(measurement -> measurement.record(value.get()));
    callbackRegistrar.run();

    meterRegistry.remove(blocking);
    value.set(20);
    callbackRegistrar.run();

    Gauge gauge = meterRegistry.find(NAME).gauge();
    assertThat(gauge).isNotNull();
    assertThat(gauge.value()).isEqualTo(20.0);
  }

  @Test
  void conflictOnlyAffectsConflictingAttributes() {
    Gauge blocking =
        Gauge.builder(NAME, () -> 42.0)
            .tags(SCOPE_TAGS)
            .tag("key", "value")
            .register(meterRegistry);
    LongCounter underTest = MicrometerLongCounter.builder(meterSharedState, NAME).build();

    assertThatCode(() -> underTest.add(10, ATTRIBUTES)).doesNotThrowAnyException();
    underTest.add(5, OTHER_ATTRIBUTES);

    Counter counter = meterRegistry.find(NAME).tag("key", "other").counter();
    assertThat(counter).isNotNull();
    assertThat(counter.count()).isEqualTo(5.0);
    assertThat(meterRegistry.getMeters()).containsExactlyInAnyOrder(blocking, counter);
  }

  @Test
  void conflictIsWarnedOncePerAttributes() {
    registerGauge();
    Gauge.builder(NAME, () -> 42.0).tags(SCOPE_TAGS).tag("key", "value").register(meterRegistry);
    LongCounter underTest = MicrometerLongCounter.builder(meterSharedState, NAME).build();
    Logger logger = Logger.getLogger(MicrometerLongCounter.class.getName());
    List<LogRecord> logRecords = new ArrayList<>();
    Handler handler =
        new Handler() {
          @Override
          public void publish(LogRecord record) {
            logRecords.add(record);
          }

          @Override
          public void flush() {}

          @Override
          public void close() {}
        };
    logger.addHandler(handler);

    try {
      underTest.add(1);
      underTest.add(1);
      underTest.add(1, ATTRIBUTES);
      underTest.add(1, ATTRIBUTES);
    } finally {
      logger.removeHandler(handler);
    }

    assertThat(logRecords).hasSize(2);
    assertThat(logRecords)
        .allSatisfy(record -> {
          assertThat(record.getLevel()).isEqualTo(Level.WARNING);
          assertThat(record.getMessage()).contains(NAME);
          assertThat(record.getThrown()).isInstanceOf(IllegalArgumentException.class);
        });
  }

  private Gauge registerGauge() {
    return Gauge.builder(NAME, () -> 42.0).tags(SCOPE_TAGS).register(meterRegistry);
  }

  private Counter registerCounter() {
    return Counter.builder(NAME).tags(SCOPE_TAGS).register(meterRegistry);
  }
}
