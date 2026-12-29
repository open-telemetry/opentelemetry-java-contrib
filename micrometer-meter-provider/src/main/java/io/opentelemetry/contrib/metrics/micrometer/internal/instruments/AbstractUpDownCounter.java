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

abstract class AbstractUpDownCounter extends AbstractInstrument {
  private final Map<Attributes, AtomicDoubleCounter> counterMap = new ConcurrentHashMap<>();

  protected AbstractUpDownCounter(InstrumentState instrumentState) {
    super(instrumentState);
  }

  protected final void add(Attributes attributes, double value) {
    AtomicDoubleCounter counter = counter(attributes);
    if (counter != null) {
      counter.increment(value);
    }
  }

  protected final void record(Attributes attributes, double value) {
    AtomicDoubleCounter counter = counter(attributes);
    if (counter != null) {
      counter.set(value);
    }
  }

  /** Returns {@code null} if the gauge could not be registered. */
  @Nullable
  protected final AtomicDoubleCounter counter(Attributes attributes) {
    return counterMap.computeIfAbsent(effectiveAttributes(attributes), this::createCounter);
  }

  /** Returns {@code null} if the gauge could not be registered. */
  @Nullable
  private AtomicDoubleCounter createCounter(Attributes attributes) {
    AtomicDoubleCounter counter = new AtomicDoubleCounter();
    Gauge gauge =
        registerMeter(
            "gauge",
            attributes,
            registry ->
                Gauge.builder(name(), counter, AtomicDoubleCounter::current)
                    .tags(attributesToTags(attributes))
                    .description(description())
                    .baseUnit(unit())
                    .register(registry));
    return gauge != null ? counter : null;
  }
}
