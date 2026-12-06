/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.ibm.mq.config;

import com.ibm.mq.constants.CMQCFC;
import com.ibm.mq.headers.pcf.PCFMessage;
import io.opentelemetry.ibm.mq.metricscollector.FilterType;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** A jackson databind class used for config. */
public final class ExcludeFilters {

  private static final Logger logger = LoggerFactory.getLogger(ExcludeFilters.class);

  private FilterType type = FilterType.NONE;
  private Set<String> values = new HashSet<>();

  public FilterType getType() {
    return type;
  }

  public void setType(FilterType type) {
    this.type = type;
  }

  public Set<String> getValues() {
    return Collections.unmodifiableSet(values);
  }

  public void setValues(Set<String> values) {
    this.values = new HashSet<>(values);
  }

  /**
   * Returns {@code true} for filter types that should be run when query time filtering was applied.
   * This allows for skipping filters that were already run at query time.
   */
  private static boolean runWhenQueryFilterApplied(FilterType type) {
    return type != FilterType.STARTSWITH && type != FilterType.EQUALS;
  }

  /**
   * Apply given exclusion filters optionally skipping the filters that were already applied at
   * query time.
   */
  public static boolean isExcluded(
      String resourceName, Collection<ExcludeFilters> excludeFilters, boolean queryFilterApplied) {
    if (excludeFilters == null) {
      return false;
    }
    for (ExcludeFilters filter : excludeFilters) {
      if (filter.isExcluded(
          resourceName,
          queryFilterApplied ? ExcludeFilters::runWhenQueryFilterApplied : type -> true)) {
        return true;
      }
    }
    return false;
  }

  private boolean isExcluded(String resourceName, Predicate<FilterType> typePredicate) {
    if (resourceName == null || resourceName.isEmpty()) {
      return true;
    }
    if (!typePredicate.test(type)) {
      return false;
    }
    switch (type) {
      case CONTAINS:
        for (String filterValue : values) {
          if (resourceName.contains(filterValue)) {
            return true;
          }
        }
        break;
      case STARTSWITH:
        for (String filterValue : values) {
          if (resourceName.startsWith(filterValue)) {
            return true;
          }
        }
        break;
      case NONE:
        return false;
      case EQUALS:
        for (String filterValue : values) {
          if (resourceName.equals(filterValue)) {
            return true;
          }
        }
        break;
      case ENDSWITH:
        for (String filterValue : values) {
          if (resourceName.endsWith(filterValue)) {
            return true;
          }
        }
    }
    return false;
  }

  /**
   * Add filters to the request. Filter types that are not supported at query time will be applied
   * later on the query result in {@link isExcluded(String, Predicate)}.
   */
  public void addFilter(PCFMessage request, int field) {
    for (String value : this.getValues()) {
      int op = 0;
      switch (type) {
        case STARTSWITH:
          op = CMQCFC.MQCFOP_NOT_LIKE;
          if (!value.endsWith("*")) {
            value += "*";
          }
          break;
        case EQUALS:
          op = CMQCFC.MQCFOP_NOT_EQUAL;
          break;
        case CONTAINS:
        case ENDSWITH:
          // neither of those filters are supported at query time.
          // These filters will be evaluated on the results instead.
          continue;
        case NONE:
          logger.warn("Invalid type of filter {}", this.getType());
          continue;
      }
      request.addFilterParameter(field, op, value);
    }
  }
}
