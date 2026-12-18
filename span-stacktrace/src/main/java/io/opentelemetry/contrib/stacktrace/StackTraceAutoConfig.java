/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.contrib.stacktrace;

import static java.util.logging.Level.FINE;
import static java.util.logging.Level.SEVERE;

import com.google.auto.service.AutoService;
import io.opentelemetry.api.config.DeclarativeConfigProperties;
import io.opentelemetry.sdk.autoconfigure.spi.AutoConfigurationCustomizer;
import io.opentelemetry.sdk.autoconfigure.spi.AutoConfigurationCustomizerProvider;
import io.opentelemetry.sdk.autoconfigure.spi.ConfigProperties;
import io.opentelemetry.sdk.trace.ReadableSpan;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.time.Duration;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.annotation.Nullable;

/** Autoconfiguration customizer that adds the {@link StackTraceSpanProcessor}. */
@AutoService(AutoConfigurationCustomizerProvider.class)
public class StackTraceAutoConfig implements AutoConfigurationCustomizerProvider {

  private static final Logger log = Logger.getLogger(StackTraceAutoConfig.class.getName());

  private static final Duration CONFIG_MIN_DURATION_DEFAULT = Duration.ofMillis(5);

  @Override
  public void customize(AutoConfigurationCustomizer config) {
    config.addTracerProviderCustomizer((providerBuilder, properties) -> {
      StackTraceSpanProcessor processor = create(properties);
      if (processor != null) {
        providerBuilder.addSpanProcessor(processor);
      }
      return providerBuilder;
    });
  }

  // visible for testing
  @Nullable
  static StackTraceSpanProcessor create(ConfigProperties properties) {
    String prefix = "otel.java.experimental.span-stacktrace.";
    Duration minDuration =
        properties.getDuration(prefix + "min-duration", CONFIG_MIN_DURATION_DEFAULT);
    if (minDuration.isNegative()) {
      return null;
    }
    String filterClass = properties.getString(prefix + "filter");

    return create(minDuration, filterClass);
  }

  // visible for testing
  static StackTraceSpanProcessor create(DeclarativeConfigProperties properties) {
    Duration minDuration =
        Duration.ofMillis(
            properties.getLong("min_duration", CONFIG_MIN_DURATION_DEFAULT.toMillis()));
    String filterClass = properties.getString("filter");

    return create(minDuration, filterClass);
  }

  private static StackTraceSpanProcessor create(
      Duration minDuration, @Nullable String filterClass) {
    long minDurationNanos = minDuration.toNanos();
    if (minDurationNanos < 0) {
      log.fine("Stack traces capture is disabled");
    } else {
      log.log(
          FINE,
          "Stack traces will be added to spans with a minimum duration of {0} nanos",
          minDurationNanos);
    }
    return new StackTraceSpanProcessor(minDurationNanos, getFilterPredicate(filterClass));
  }

  private static Predicate<ReadableSpan> getFilterPredicate(@Nullable String filterClass) {
    Predicate<ReadableSpan> filter = null;
    if (filterClass != null) {
      Class<?> filterType = getFilterType(filterClass);
      if (filterType != null) {
        filter = getFilterInstance(filterType);
      }
    }

    if (filter == null) {
      // if value is set, lack of filtering is likely an error and must be reported
      Level disabledLogLevel = filterClass != null ? SEVERE : FINE;
      log.log(disabledLogLevel, "Span stacktrace filtering disabled");
      return span -> true;
    } else {
      log.fine("Span stacktrace filtering enabled with: " + filterClass);
      return filter;
    }
  }

  @Nullable
  private static Class<?> getFilterType(String filterClass) {
    try {
      Class<?> filterType = Class.forName(filterClass);
      if (!Predicate.class.isAssignableFrom(filterType)) {
        log.severe("Filter must be a subclass of java.util.function.Predicate");
        return null;
      }
      return filterType;
    } catch (ClassNotFoundException e) {
      log.severe("Unable to load filter class: " + filterClass);
      return null;
    }
  }

  @Nullable
  @SuppressWarnings("unchecked") // filterType must implement Predicate<ReadableSpan>
  private static Predicate<ReadableSpan> getFilterInstance(Class<?> filterType) {
    try {
      Constructor<?> constructor = filterType.getConstructor();
      return (Predicate<ReadableSpan>) constructor.newInstance();
    } catch (NoSuchMethodException
        | InstantiationException
        | IllegalAccessException
        | InvocationTargetException e) {
      log.severe("Unable to create filter instance with no-arg constructor: " + filterType);
      return null;
    }
  }
}
