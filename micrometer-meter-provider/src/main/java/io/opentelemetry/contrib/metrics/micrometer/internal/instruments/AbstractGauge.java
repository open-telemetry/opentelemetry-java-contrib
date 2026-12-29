/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.contrib.metrics.micrometer.internal.instruments;

import io.micrometer.core.instrument.Gauge;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.contrib.metrics.micrometer.internal.state.InstrumentState;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Nullable;

abstract class AbstractGauge extends AbstractInstrument {
  private final Map<Attributes, AtomicDoubleCounter> gaugeMap = new ConcurrentHashMap<>();

  protected AbstractGauge(InstrumentState instrumentState) {
    super(instrumentState);
  }

  protected final void record(Attributes attributes, double value) {
    AtomicDoubleCounter counter =
        gaugeMap.computeIfAbsent(effectiveAttributes(attributes), this::createAsyncGauge);
    if (counter != null) {
      counter.set(value);
    }
  }

  /** Returns {@code null} if the gauge could not be registered. */
  @Nullable
  private AtomicDoubleCounter createAsyncGauge(Attributes attributes) {
    AtomicDoubleCounter counter = new AtomicDoubleCounter();
    Gauge gauge =
        registerMeter(
            "gauge",
            attributes,
            registry ->
                Gauge.builder(name(), counter, AtomicDoubleCounter::current)
                    .description(description())
                    .baseUnit(unit())
                    .tags(attributesToTags(attributes))
                    .register(registry));
    return gauge != null ? counter : null;
  }
}
