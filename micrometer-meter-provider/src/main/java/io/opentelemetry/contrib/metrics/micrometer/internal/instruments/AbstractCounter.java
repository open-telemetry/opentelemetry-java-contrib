/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.contrib.metrics.micrometer.internal.instruments;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.FunctionCounter;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.contrib.metrics.micrometer.internal.state.InstrumentState;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Nullable;

abstract class AbstractCounter extends AbstractInstrument {
  private final Map<Attributes, AtomicDoubleCounter> counterMap = new ConcurrentHashMap<>();

  protected AbstractCounter(InstrumentState instrumentState) {
    super(instrumentState);
  }

  /**
   * Returns the counter for the given attributes, or {@code null} if it could not be registered.
   */
  @Nullable
  protected final Counter counter(Attributes attributes) {
    return registerMeter(
        "counter",
        attributes,
        registry ->
            Counter.builder(name())
                .tags(attributesToTags(attributes))
                .description(description())
                .baseUnit(unit())
                .register(registry));
  }

  protected final void increment(Attributes attributes, double value) {
    if (value >= 0.0) {
      Counter counter = counter(attributes);
      if (counter != null) {
        counter.increment(value);
      }
    }
  }

  protected final void setMonotonically(Attributes attributes, double value) {
    AtomicDoubleCounter counter =
        counterMap.computeIfAbsent(effectiveAttributes(attributes), this::createAsyncCounter);
    if (counter != null) {
      counter.setMonotonically(value);
    }
  }

  /** Returns {@code null} if the function counter could not be registered. */
  @Nullable
  private AtomicDoubleCounter createAsyncCounter(Attributes attributes) {
    AtomicDoubleCounter counter = new AtomicDoubleCounter();
    FunctionCounter functionCounter =
        registerMeter(
            "function counter",
            attributes,
            registry ->
                FunctionCounter.builder(name(), counter, AtomicDoubleCounter::current)
                    .description(description())
                    .baseUnit(unit())
                    .tags(attributesToTags(attributes))
                    .register(registry));
    return functionCounter != null ? counter : null;
  }
}
