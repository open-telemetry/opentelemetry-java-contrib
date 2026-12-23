/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.contrib.disk.buffering.internal.serialization.mapping.logs;

import static io.opentelemetry.contrib.disk.buffering.internal.serialization.mapping.spans.SpanDataMapper.flagsFromInt;
import static io.opentelemetry.contrib.disk.buffering.internal.utils.ProtobufTools.toUnsignedInt;
import static java.util.stream.Collectors.toList;

import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.common.KeyValue;
import io.opentelemetry.api.common.Value;
import io.opentelemetry.api.common.ValueType;
import io.opentelemetry.api.logs.Severity;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.contrib.disk.buffering.internal.serialization.mapping.common.AttributesMapper;
import io.opentelemetry.contrib.disk.buffering.internal.serialization.mapping.common.ByteStringMapper;
import io.opentelemetry.contrib.disk.buffering.internal.serialization.mapping.logs.models.LogRecordDataImpl;
import io.opentelemetry.proto.common.v1.AnyValue;
import io.opentelemetry.proto.logs.v1.LogRecord;
import io.opentelemetry.proto.logs.v1.SeverityNumber;
import io.opentelemetry.sdk.common.InstrumentationScopeInfo;
import io.opentelemetry.sdk.logs.data.LogRecordData;
import io.opentelemetry.sdk.resources.Resource;
import java.util.ArrayList;
import java.util.List;

/**
 * Maps between {@link LogRecordData} and proto {@link LogRecord} values.
 *
 * <p>This class is internal and is hence not for public use. Its APIs are unstable and can change
 * at any time.
 */
public final class LogRecordDataMapper {

  private static final LogRecordDataMapper INSTANCE = new LogRecordDataMapper();

  private static final AnyValue EMPTY_BODY = new AnyValue.Builder().build();

  public static LogRecordDataMapper getInstance() {
    return INSTANCE;
  }

  public LogRecord mapToProto(LogRecordData source) {
    LogRecord.Builder logRecord = new LogRecord.Builder();

    logRecord.time_unix_nano(source.getTimestampEpochNanos());
    logRecord.observed_time_unix_nano(source.getObservedTimestampEpochNanos());
    if (source.getSeverity() != null) {
      logRecord.severity_number(severityToProto(source.getSeverity()));
    }
    if (source.getSeverityText() != null) {
      logRecord.severity_text(source.getSeverityText());
    }
    if (source.getBodyValue() != null) {
      logRecord.body(AttributesMapper.valueToAnyValue(source.getBodyValue()));
    }

    byte flags = source.getSpanContext().getTraceFlags().asByte();
    logRecord.flags(toUnsignedInt(flags));

    addExtrasToProtoBuilder(source, logRecord);

    return logRecord.build();
  }

  private static void addExtrasToProtoBuilder(LogRecordData source, LogRecord.Builder target) {
    target.attributes.addAll(
        AttributesMapper.getInstance().attributesToProto(source.getAttributes()));
    SpanContext spanContext = source.getSpanContext();
    target.span_id(ByteStringMapper.getInstance().stringToProto(spanContext.getSpanId()));
    target.trace_id(ByteStringMapper.getInstance().stringToProto(spanContext.getTraceId()));
    target.dropped_attributes_count(
        source.getTotalAttributeCount() - source.getAttributes().size());
    if (source.getEventName() != null) {
      target.event_name(source.getEventName());
    }
  }

  public LogRecordData mapToSdk(
      LogRecord source, Resource resource, InstrumentationScopeInfo scopeInfo) {
    LogRecordDataImpl.Builder logRecordData = LogRecordDataImpl.builder();

    logRecordData.setTimestampEpochNanos(source.time_unix_nano);
    logRecordData.setObservedTimestampEpochNanos(source.observed_time_unix_nano);
    logRecordData.setSeverity(severityNumberToSdk(source.severity_number));
    logRecordData.setSeverityText(source.severity_text);
    if (source.body != null) {
      Value<?> body = anyValueToBody(source.body);
      // An unset AnyValue is still read as an empty string when it is the whole body, as it was
      // before typed bodies were supported. Nested empty values keep their type.
      logRecordData.setBodyValue(body.getType() == ValueType.EMPTY ? Value.of("") : body);
    }

    addExtrasToSdkItemBuilder(source, logRecordData, resource, scopeInfo);

    return logRecordData.build();
  }

  private static void addExtrasToSdkItemBuilder(
      LogRecord source,
      LogRecordDataImpl.Builder target,
      Resource resource,
      InstrumentationScopeInfo scopeInfo) {
    Attributes attributes = AttributesMapper.getInstance().protoToAttributes(source.attributes);
    target.setAttributes(attributes);
    target.setSpanContext(
        SpanContext.create(
            ByteStringMapper.getInstance().protoToString(source.trace_id),
            ByteStringMapper.getInstance().protoToString(source.span_id),
            flagsFromInt(source.flags),
            TraceState.getDefault()));
    target.setTotalAttributeCount(source.dropped_attributes_count + attributes.size());
    target.setResource(resource);
    target.setInstrumentationScopeInfo(scopeInfo);
    target.setEventName(source.event_name);
  }

  private static SeverityNumber severityToProto(Severity severity) {
    return SeverityNumber.fromValue(severity.getSeverityNumber());
  }

  private static Value<?> anyValueToBody(AnyValue source) {
    if (source.string_value != null) {
      return Value.of(source.string_value);
    } else if (source.int_value != null) {
      return Value.of(source.int_value);
    } else if (source.double_value != null) {
      return Value.of(source.double_value);
    } else if (source.bool_value != null) {
      return Value.of(source.bool_value);
    } else if (source.bytes_value != null) {
      return Value.of(source.bytes_value.toByteArray());
    } else if (source.kvlist_value != null) {
      // The entries are kept in a list instead of a map to preserve their order and to tolerate
      // duplicated keys, both of which are allowed by Value.of(KeyValue...).
      List<KeyValue> kvList = new ArrayList<>(source.kvlist_value.values.size());
      for (io.opentelemetry.proto.common.v1.KeyValue keyValue : source.kvlist_value.values) {
        kvList.add(KeyValue.of(keyValue.key, anyValueToBody(keyValue.value)));
      }
      return Value.of(kvList.toArray(new KeyValue[0]));
    } else if (source.array_value != null) {
      return Value.of(
          source.array_value.values.stream()
              .map(LogRecordDataMapper::anyValueToBody)
              .collect(toList()));
    } else if (source.equals(EMPTY_BODY)) {
      // An AnyValue without any field set is how an empty value is encoded.
      return Value.empty();
    }
    throw new IllegalArgumentException("Unrecognized AnyValue type");
  }

  private static Severity severityNumberToSdk(SeverityNumber source) {
    for (Severity value : Severity.values()) {
      if (value.getSeverityNumber() == source.getValue()) {
        return value;
      }
    }
    throw new IllegalArgumentException();
  }
}
