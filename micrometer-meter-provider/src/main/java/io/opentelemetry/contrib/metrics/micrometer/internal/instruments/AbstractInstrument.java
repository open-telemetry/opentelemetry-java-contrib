/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.contrib.metrics.micrometer.internal.instruments;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.ObservableDoubleMeasurement;
import io.opentelemetry.api.metrics.ObservableLongMeasurement;
import io.opentelemetry.contrib.metrics.micrometer.CallbackRegistration;
import io.opentelemetry.contrib.metrics.micrometer.internal.state.InstrumentState;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.annotation.Nullable;

abstract class AbstractInstrument {
  private final InstrumentState instrumentState;
  private final Logger logger;
  private final Tag instrumentationNameTag;
  private final Tag instrumentationVersionTag;
  @Nullable private final Set<AttributeKey<?>> attributeKeySet;
  private final Map<Attributes, Iterable<Tag>> attributesTagsCache;
  private final Set<Attributes> warnedRegistrationFailures;

  protected AbstractInstrument(InstrumentState instrumentState) {
    this.instrumentState = instrumentState;
    this.logger = Logger.getLogger(getClass().getName());
    this.instrumentationNameTag = instrumentState.instrumentationScopeNameTag();
    this.instrumentationVersionTag = instrumentState.instrumentationScopeVersionTag();
    List<AttributeKey<?>> attributes = instrumentState.attributesAdvice();
    if (attributes != null) {
      attributeKeySet = new HashSet<>(attributes);
    } else {
      attributeKeySet = null;
    }
    this.attributesTagsCache = new ConcurrentHashMap<>();
    this.warnedRegistrationFailures = ConcurrentHashMap.newKeySet();
  }

  protected final MeterRegistry meterRegistry() {
    return instrumentState.meterRegistry();
  }

  protected final String name() {
    return instrumentState.name();
  }

  @Nullable
  protected final String description() {
    return instrumentState.description();
  }

  @Nullable
  protected final String unit() {
    return instrumentState.unit();
  }

  protected final Attributes effectiveAttributes(@Nullable Attributes attributes) {
    if (attributes == null) {
      return Attributes.empty();
    }
    if (attributeKeySet == null) {
      return attributes;
    }
    return attributes.toBuilder().removeIf(key -> !attributeKeySet.contains(key)).build();
  }

  @SuppressWarnings("PreferredInterfaceType")
  protected final Iterable<Tag> attributesToTags(Attributes attributes) {
    return attributesTagsCache.computeIfAbsent(
        effectiveAttributes(attributes), this::calculateTags);
  }

  @SuppressWarnings("PreferredInterfaceType")
  private Iterable<Tag> calculateTags(Attributes attributes) {
    Attributes effectiveAttributes = effectiveAttributes(attributes);
    List<Tag> list = new ArrayList<>(effectiveAttributes.size() + 2);
    effectiveAttributes.forEach(
        (attributeKey, value) -> list.add(Tag.of(attributeKey.getKey(), Objects.toString(value))));

    list.add(instrumentationNameTag);
    list.add(instrumentationVersionTag);
    return Collections.unmodifiableList(list);
  }

  /**
   * Registers a meter with the {@link MeterRegistry}, returning {@code null} if Micrometer rejects
   * the registration.
   *
   * <p>Micrometer throws {@link IllegalArgumentException} when a meter of a different type is
   * already registered with the same name and tags. Recording a measurement must never throw into
   * application code, so the measurement which triggered the failed registration is dropped and a
   * warning is logged.
   *
   * <p>The failure is not remembered: the registration is attempted again on the next measurement,
   * so measurements are recorded again as soon as the conflicting meter is removed from the
   * registry. Only the warning is limited to once per set of attributes, to keep a persistent
   * conflict from flooding the logs.
   *
   * @param meterType the type of meter being registered, for logging
   * @param attributes the attributes of the measurement being recorded
   * @param registration registers the meter with the given registry
   * @return the registered meter, or {@code null} if the registration failed
   */
  @Nullable
  protected final <T> T registerMeter(
      String meterType, Attributes attributes, Function<MeterRegistry, T> registration) {
    try {
      return registration.apply(meterRegistry());
    } catch (IllegalArgumentException e) {
      Attributes effectiveAttributes = effectiveAttributes(attributes);
      if (warnedRegistrationFailures.add(effectiveAttributes)) {
        logger.log(
            Level.WARNING,
            "Unable to register a Micrometer "
                + meterType
                + " meter for instrument \""
                + name()
                + "\" with tags "
                + attributesToTags(attributes)
                + "; dropping the measurement. A meter of a different type may already be"
                + " registered with the same name and tags. The registration is retried on the"
                + " next measurement.",
            e);
      }
      return null;
    }
  }

  protected final CallbackRegistration registerLongCallback(
      Consumer<ObservableLongMeasurement> callback, ObservableLongMeasurement measurement) {
    return registerCallback(() -> callback.accept(measurement));
  }

  protected final CallbackRegistration registerDoubleCallback(
      Consumer<ObservableDoubleMeasurement> callback, ObservableDoubleMeasurement measurement) {
    return registerCallback(() -> callback.accept(measurement));
  }

  protected final CallbackRegistration registerCallback(Runnable callback) {
    return instrumentState.registerCallback(invokeSafely(callback));
  }

  private Runnable invokeSafely(Runnable runnable) {
    return () -> {
      try {
        runnable.run();
      } catch (Error error) {
        throw error;
      } catch (Throwable throwable) {
        logger.log(
            Level.WARNING,
            "An exception occurred invoking callback for instrument "
                + instrumentState.name()
                + ".",
            throwable);
      }
    };
  }
}
