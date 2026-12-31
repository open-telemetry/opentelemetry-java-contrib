/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.contrib.disk.buffering.internal.storage;

import static io.opentelemetry.contrib.disk.buffering.internal.storage.TestData.FIRST_LOG_RECORD;
import static io.opentelemetry.contrib.disk.buffering.internal.storage.TestData.SECOND_LOG_RECORD;
import static java.util.Collections.emptyList;
import static java.util.Collections.singletonList;
import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.contrib.disk.buffering.storage.SignalStorage;
import io.opentelemetry.contrib.disk.buffering.storage.impl.FileLogRecordStorage;
import io.opentelemetry.contrib.disk.buffering.storage.impl.FileStorageConfiguration;
import io.opentelemetry.sdk.logs.data.LogRecordData;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileSignalStorageTest {
  @TempDir private File directory;

  @Test
  void emptyBatchDoesNotHideLaterBatches() throws IOException {
    try (SignalStorage.LogRecord storage = createStorage()) {
      assertThat(storage.write(singletonList(FIRST_LOG_RECORD)).isSuccess()).isTrue();
      assertThat(storage.write(emptyList()).isSuccess()).isTrue();
      assertThat(storage.write(singletonList(SECOND_LOG_RECORD)).isSuccess()).isTrue();
    }

    List<LogRecordData> stored = new ArrayList<>();
    try (SignalStorage.LogRecord storage = createStorage()) {
      for (Collection<LogRecordData> batch : storage) {
        stored.addAll(batch);
      }
    }

    assertThat(stored).containsExactly(FIRST_LOG_RECORD, SECOND_LOG_RECORD);
  }

  private SignalStorage.LogRecord createStorage() {
    return FileLogRecordStorage.create(
        directory, FileStorageConfiguration.builder().setMinFileAgeForReadMillis(0).build());
  }
}
