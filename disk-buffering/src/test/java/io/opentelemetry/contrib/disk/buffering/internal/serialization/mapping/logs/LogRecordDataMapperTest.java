/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.contrib.disk.buffering.internal.serialization.mapping.logs;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.api.common.KeyValue;
import io.opentelemetry.api.common.Value;
import io.opentelemetry.api.logs.Severity;
import io.opentelemetry.contrib.disk.buffering.internal.serialization.mapping.logs.models.LogRecordDataImpl;
import io.opentelemetry.contrib.disk.buffering.testutils.TestData;
import io.opentelemetry.proto.common.v1.AnyValue;
import io.opentelemetry.proto.logs.v1.LogRecord;
import io.opentelemetry.sdk.common.InstrumentationScopeInfo;
import io.opentelemetry.sdk.logs.data.LogRecordData;
import io.opentelemetry.sdk.resources.Resource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class LogRecordDataMapperTest {

  private static final LogRecordData LOG_RECORD = logRecordWithBody(Value.of("Log body"));

  private static final LogRecordData LOG_RECORD_WITH_EMPTY_STRING_BODY =
      logRecordWithBody(Value.of(""));

  private static LogRecordData logRecordWithBody(Value<?> body) {
    return LogRecordDataImpl.builder()
        .setResource(TestData.RESOURCE_FULL)
        .setSpanContext(TestData.SPAN_CONTEXT)
        .setInstrumentationScopeInfo(TestData.INSTRUMENTATION_SCOPE_INFO_FULL)
        .setAttributes(TestData.ATTRIBUTES)
        .setBodyValue(body)
        .setSeverity(Severity.DEBUG)
        .setSeverityText("Log severity text")
        .setTimestampEpochNanos(100L)
        .setObservedTimestampEpochNanos(200L)
        .setTotalAttributeCount(3)
        .setEventName("my.event.name")
        .build();
  }

  @Test
  void verifyMapping() throws IOException {
    LogRecord proto = encodeAndDecode(mapToProto(LOG_RECORD));

    assertThat(mapToSdk(proto, LOG_RECORD.getResource(), LOG_RECORD.getInstrumentationScopeInfo()))
        .isEqualTo(LOG_RECORD);
  }

  @Test
  void verifyEmptyBodyMapping() throws IOException {
    LogRecord proto = encodeAndDecode(mapToProto(LOG_RECORD_WITH_EMPTY_STRING_BODY));

    LogRecord emptyBodyProto =
        proto
            .newBuilder()
            // It can't be replicated in tests, but in production, after decoding the protobuf,
            // we ended up with an empty AnyValue when the original body was an empty string.
            // So we are faking it.
            .body(new AnyValue.Builder().build())
            .build();

    assertThat(
            mapToSdk(
                emptyBodyProto,
                LOG_RECORD_WITH_EMPTY_STRING_BODY.getResource(),
                LOG_RECORD_WITH_EMPTY_STRING_BODY.getInstrumentationScopeInfo()))
        .isEqualTo(LOG_RECORD_WITH_EMPTY_STRING_BODY);
  }

  static Stream<Value<?>> nonStringBodies() {
    // The keys are intentionally not in hash order to verify that the entry order is preserved.
    Map<String, Value<?>> kvList = new LinkedHashMap<>();
    kvList.put("z", Value.of(1L));
    kvList.put("a", Value.of("first"));

    Map<String, Value<?>> nestedKvList = new LinkedHashMap<>();
    nestedKvList.put("nested", Value.of(true));

    return Stream.of(
        Value.of(true),
        Value.of(42L),
        Value.of(3.14),
        Value.of("hello world".getBytes(StandardCharsets.UTF_8)),
        Value.of(Value.of("str"), Value.of(123L), Value.of(true)),
        Value.of(kvList),
        Value.of(
            KeyValue.of("list", Value.of(Value.of(1L), Value.of(2L))),
            KeyValue.of("map", Value.of(nestedKvList))),
        Value.of(KeyValue.of("dup", Value.of(1L)), KeyValue.of("dup", Value.of(2L))));
  }

  @ParameterizedTest
  @MethodSource("nonStringBodies")
  void verifyNonStringBodyMapping(Value<?> body) throws IOException {
    LogRecordData logRecord = logRecordWithBody(body);

    LogRecord proto = encodeAndDecode(mapToProto(logRecord));

    assertThat(proto.body.string_value).isNull();
    assertThat(mapToSdk(proto, logRecord.getResource(), logRecord.getInstrumentationScopeInfo()))
        .isEqualTo(logRecord);
  }

  @Test
  void verifyEmptyValueBodyMapping() throws IOException {
    LogRecordData logRecord = logRecordWithBody(Value.empty());

    LogRecord proto = encodeAndDecode(mapToProto(logRecord));
    // As in verifyEmptyBodyMapping, the empty body is faked here because it doesn't survive the
    // protobuf encoding.
    proto = proto.newBuilder().body(new AnyValue.Builder().build()).build();

    LogRecordData result =
        mapToSdk(proto, logRecord.getResource(), logRecord.getInstrumentationScopeInfo());

    // An empty value has no representation of its own in the wire format: it is encoded as an
    // AnyValue without any field set, which is indistinguishable from an empty string body.
    assertThat(result.getBodyValue()).isEqualTo(Value.of(""));
  }

  @Test
  void verifyEmptyValuesInArrayBodyMapping() throws IOException {
    // An empty value and an empty string are both nested here: they must stay distinguishable
    // after the round trip.
    Value<?> body = Value.of(Value.empty(), Value.of(""), Value.of(1L));
    LogRecordData logRecord = logRecordWithBody(body);

    LogRecord proto = encodeAndDecode(mapToProto(logRecord));

    assertThat(
            mapToSdk(proto, logRecord.getResource(), logRecord.getInstrumentationScopeInfo())
                .getBodyValue())
        .isEqualTo(body);
  }

  @Test
  void verifyEmptyValuesInKeyValueListBodyMapping() throws IOException {
    // An empty value and an empty string are both nested here: they must stay distinguishable
    // after the round trip.
    Value<?> body =
        Value.of(KeyValue.of("empty", Value.empty()), KeyValue.of("blank", Value.of("")));
    LogRecordData logRecord = logRecordWithBody(body);

    LogRecord proto = encodeAndDecode(mapToProto(logRecord));

    assertThat(
            mapToSdk(proto, logRecord.getResource(), logRecord.getInstrumentationScopeInfo())
                .getBodyValue())
        .isEqualTo(body);
  }

  private static LogRecord mapToProto(LogRecordData data) {
    return LogRecordDataMapper.getInstance().mapToProto(data);
  }

  private static LogRecordData mapToSdk(
      LogRecord data, Resource resource, InstrumentationScopeInfo scopeInfo) {
    return LogRecordDataMapper.getInstance().mapToSdk(data, resource, scopeInfo);
  }

  private static LogRecord encodeAndDecode(LogRecord proto) throws IOException {
    return LogRecord.ADAPTER.decode(proto.encode());
  }
}
