/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.contrib.gcp.resource;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static java.util.Collections.emptyMap;
import static java.util.Collections.singletonMap;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import io.github.netmikey.logunit.api.LogCapturer;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.event.Level;

@WireMockTest(httpPort = 8090)
class GcpMetadataConfigTest {
  @RegisterExtension
  LogCapturer logs = LogCapturer.create().captureForType(GcpMetadataConfig.class, Level.WARN);

  private static final String mockProjectId = "pid";
  private static final String mockZone = "country-region-zone";
  private static final String mockRegion = "country-region1";
  private static final String mockInstanceId = "instance-id";
  private static final String mockInstanceName = "instance-name";
  private static final String mockInstanceType = "instance-type";
  private static final String mockClusterName = "cluster-name";
  private static final String mockClusterLocation = "cluster-location";
  private static final String mockHostname = "hostname";

  private final GcpMetadataConfig mockMetadataConfig =
      new GcpMetadataConfig("http://localhost:8090/");

  @BeforeEach
  public void setupMockMetadataConfig() {
    TestUtils.stubEndpoint("/project/project-id", mockProjectId);
    TestUtils.stubEndpoint("/instance/zone", mockZone);
    TestUtils.stubEndpoint("/instance/region", mockRegion);
    TestUtils.stubEndpoint("/instance/id", mockInstanceId);
    TestUtils.stubEndpoint("/instance/name", mockInstanceName);
    TestUtils.stubEndpoint("/instance/machine-type", mockInstanceType);
    TestUtils.stubEndpoint("/instance/attributes/cluster-name", mockClusterName);
    TestUtils.stubEndpoint("/instance/attributes/cluster-location", mockClusterLocation);
    TestUtils.stubEndpoint("/instance/hostname", mockHostname);
  }

  @Test
  void testGetProjectId() {
    assertEquals(mockProjectId, mockMetadataConfig.getProjectId());
  }

  /** Test Zone Retrieval */
  @ParameterizedTest
  @MethodSource("provideZoneRetrievalArguments")
  void testGetZone(String stubbedMockZone, String expectedMockZone) {
    TestUtils.stubEndpoint("/instance/zone", stubbedMockZone);
    assertEquals(expectedMockZone, mockMetadataConfig.getZone());
  }

  private static Stream<Arguments> provideZoneRetrievalArguments() {
    return Stream.of(
        Arguments.of(mockZone, mockZone),
        Arguments.of(
            "projects/640212054955/zones/australia-southeast1-a", "australia-southeast1-a"),
        Arguments.of("", null),
        Arguments.of(null, null));
  }

  /** Test Region Retrieval */
  @ParameterizedTest
  @MethodSource("provideRegionRetrievalArguments")
  void testGetRegion(String stubbedMockRegion, String expectedMockRegion) {
    TestUtils.stubEndpoint("/instance/region", stubbedMockRegion);
    assertEquals(expectedMockRegion, mockMetadataConfig.getRegion());
  }

  private static Stream<Arguments> provideRegionRetrievalArguments() {
    return Stream.of(
        Arguments.of(mockRegion, mockRegion),
        Arguments.of("projects/640212054955/regions/us-central1", "us-central1"),
        Arguments.of("", null),
        Arguments.of(null, null));
  }

  /** Test Region Retrieval from Zone */
  @ParameterizedTest
  @MethodSource("provideZoneArguments")
  void testGetRegionFromZone(String stubbedMockZone, String expectedRegion) {
    TestUtils.stubEndpoint("/instance/zone", stubbedMockZone);
    assertEquals(expectedRegion, mockMetadataConfig.getRegionFromZone());
  }

  private static Stream<Arguments> provideZoneArguments() {
    return Stream.of(
        Arguments.of(mockZone, "country-region"),
        Arguments.of("projects/640212054955/zones/australia-southeast1-a", "australia-southeast1"),
        Arguments.of("country-region", null),
        Arguments.of("", null),
        Arguments.of(null, null));
  }

  /** Test Machine Type Retrieval */
  @ParameterizedTest
  @MethodSource("provideMachineTypeRetrievalArguments")
  void testGetMachineType(String stubbedMockMachineType, String expectedMockMachineType) {
    TestUtils.stubEndpoint("/instance/machine-type", stubbedMockMachineType);
    assertEquals(expectedMockMachineType, mockMetadataConfig.getMachineType());
  }

  private static Stream<Arguments> provideMachineTypeRetrievalArguments() {
    return Stream.of(
        Arguments.of(mockInstanceType, mockInstanceType),
        Arguments.of("projects/640212054955/machineTypes/e2-medium", "e2-medium"),
        Arguments.of("", null),
        Arguments.of(null, null));
  }

  @Test
  void testGetInstanceId() {
    assertEquals(mockInstanceId, mockMetadataConfig.getInstanceId());
  }

  @Test
  void testGetClusterName() {
    assertEquals(mockClusterName, mockMetadataConfig.getClusterName());
  }

  @Test
  void testGetClusterLocation() {
    assertEquals(mockClusterLocation, mockMetadataConfig.getClusterLocation());
  }

  @Test
  void testGetInstanceHostName() {
    assertEquals(mockHostname, mockMetadataConfig.getInstanceHostName());
  }

  @Test
  void testGetInstanceName() {
    assertEquals(mockInstanceName, mockMetadataConfig.getInstanceName());
  }

  @Test
  void testGetCreatedBy() {
    String createdBy = "projects/123456789/zones/us-central1-a/instanceGroupManagers/my-mig";
    TestUtils.stubEndpoint("/instance/attributes/created-by", createdBy);
    assertEquals(createdBy, mockMetadataConfig.getCreatedBy());
  }

  /** Test MIG Retrieval from created-by */
  @ParameterizedTest
  @MethodSource("provideCreatedByArguments")
  void testGetMigFromCreatedBy(
      String stubbedCreatedBy,
      String expectedMigName,
      String expectedMigZone,
      String expectedMigRegion) {
    TestUtils.stubEndpoint("/instance/attributes/created-by", stubbedCreatedBy);
    assertEquals(expectedMigName, mockMetadataConfig.getMigNameFromCreatedBy());
    assertEquals(expectedMigZone, mockMetadataConfig.getMigZoneFromCreatedBy());
    assertEquals(expectedMigRegion, mockMetadataConfig.getMigRegionFromCreatedBy());
  }

  private static Stream<Arguments> provideCreatedByArguments() {
    return Stream.of(
        Arguments.of(
            "projects/123456789/zones/us-central1-a/instanceGroupManagers/my-zonal-mig",
            "my-zonal-mig",
            "us-central1-a",
            null),
        Arguments.of(
            "projects/123456789/regions/us-central1/instanceGroupManagers/my-regional-mig",
            "my-regional-mig",
            null,
            "us-central1"),
        Arguments.of(
            "projects/123456789/zones/us-central1-a/otherResource/not-a-mig", null, null, null),
        Arguments.of("", null, null, null),
        Arguments.of(null, null, null, null));
  }

  @Test
  void testGetMigFromCreatedByWhenMissing() {
    assertThat(mockMetadataConfig.getMigNameFromCreatedBy()).isNull();
    assertThat(mockMetadataConfig.getMigZoneFromCreatedBy()).isNull();
    assertThat(mockMetadataConfig.getMigRegionFromCreatedBy()).isNull();
  }

  @Test
  void testOversizedResponseIsTruncatedTo4096Chars() {
    String oversized = new String(new char[8192]).replace('\0', 'x');
    TestUtils.stubEndpoint("/project/project-id", oversized);
    String result = new GcpMetadataConfig("http://localhost:8090/").getProjectId();
    assertThat(result).hasSize(4096).isEqualTo(new String(new char[4096]).replace('\0', 'x'));
  }

  @Test
  void testTrailingNewlineIsStripped() {
    TestUtils.stubEndpoint("/project/project-id", "my-project\n");
    assertThat(new GcpMetadataConfig("http://localhost:8090/").getProjectId())
        .isEqualTo("my-project");
  }

  @Test
  void testTrailingCrlfIsStripped() {
    TestUtils.stubEndpoint("/project/project-id", "my-project\r\n");
    assertThat(new GcpMetadataConfig("http://localhost:8090/").getProjectId())
        .isEqualTo("my-project");
  }

  @Test
  void testDefaultTimeoutsAndUrl() throws IOException {
    GcpMetadataConfig config = new GcpMetadataConfig(new EnvVarMock(emptyMap()));
    HttpURLConnection connection = config.openConnection("project/project-id");

    assertThat(connection.getURL().toString())
        .isEqualTo("http://metadata.google.internal/computeMetadata/v1/project/project-id");
    assertThat(connection.getConnectTimeout()).isEqualTo(2_000);
    assertThat(connection.getReadTimeout()).isEqualTo(5_000);
    assertThat(connection.getInstanceFollowRedirects()).isFalse();
    assertThat(connection.getRequestProperty("Metadata-Flavor")).isEqualTo("Google");
  }

  @Test
  void testCustomTimeoutsConfiguredOnConnection() throws IOException {
    GcpMetadataConfig config = new GcpMetadataConfig("http://localhost:8090/", 123, 456);
    HttpURLConnection connection = config.openConnection("project/project-id");

    assertThat(connection.getConnectTimeout()).isEqualTo(123);
    assertThat(connection.getReadTimeout()).isEqualTo(456);
  }

  @Test
  void testReadTimeoutReturnsNull() {
    stubFor(
        get(urlEqualTo("/project/project-id"))
            .willReturn(
                aResponse()
                    .withHeader("Metadata-Flavor", "Google")
                    .withBody("slow-pid")
                    .withFixedDelay(1_500)));

    GcpMetadataConfig config = new GcpMetadataConfig("http://localhost:8090/", 500, 100);
    assertThat(config.getProjectId()).isNull();
  }

  @Test
  void testResponseWithinTimeoutSucceeds() {
    stubFor(
        get(urlEqualTo("/project/project-id"))
            .willReturn(
                aResponse()
                    .withHeader("Metadata-Flavor", "Google")
                    .withBody("fast-pid")
                    .withFixedDelay(50)));

    GcpMetadataConfig config = new GcpMetadataConfig("http://localhost:8090/", 2_000, 2_000);
    assertThat(config.getProjectId()).isEqualTo("fast-pid");
  }

  @ParameterizedTest
  @ValueSource(strings = {"localhost:8090", "  localhost:8090  "})
  void testGceMetadataHostOverride(String metadataHost) {
    TestUtils.stubEndpoint("/computeMetadata/v1/project/project-id", "override-pid");
    GcpMetadataConfig config =
        new GcpMetadataConfig(new EnvVarMock(singletonMap("GCE_METADATA_HOST", metadataHost)));

    assertThat(config.getProjectId()).isEqualTo("override-pid");
  }

  @Test
  void testGceMetadataHostWithPathPrefix() {
    TestUtils.stubEndpoint("/gcp-mock/computeMetadata/v1/project/project-id", "prefix-pid");
    GcpMetadataConfig config =
        new GcpMetadataConfig(
            new EnvVarMock(singletonMap("GCE_METADATA_HOST", "localhost:8090/gcp-mock")));

    assertThat(config.getProjectId()).isEqualTo("prefix-pid");
  }

  @Test
  void testGceMetadataHostWithUnderscore() throws IOException {
    GcpMetadataConfig config =
        new GcpMetadataConfig(
            new EnvVarMock(singletonMap("GCE_METADATA_HOST", "metadata_server:8080")));

    assertThat(config.openConnection("project/project-id").getURL().toString())
        .isEqualTo("http://metadata_server:8080/computeMetadata/v1/project/project-id");
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", "   "})
  void testGceMetadataHostUnsetOrBlankUsesDefault(String metadataHost) throws IOException {
    Map<String, String> env = new HashMap<>();
    env.put("GCE_METADATA_HOST", metadataHost);
    GcpMetadataConfig config = new GcpMetadataConfig(new EnvVarMock(env));

    assertThat(config.openConnection("project/project-id").getURL().toString())
        .isEqualTo("http://metadata.google.internal/computeMetadata/v1/project/project-id");
  }

  @ParameterizedTest
  @ValueSource(strings = {"[::1]", "[::1]:8090"})
  void testGceMetadataHostIpv6(String metadataHost) throws IOException {
    GcpMetadataConfig config =
        new GcpMetadataConfig(new EnvVarMock(singletonMap("GCE_METADATA_HOST", metadataHost)));

    assertThat(config.openConnection("project/project-id").getURL().toString())
        .isEqualTo("http://" + metadataHost + "/computeMetadata/v1/project/project-id");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        ":8090",
        "localhost:0",
        "localhost:65536",
        "localhost:99999",
        "localhost:notaport",
        "[::1]:99999",
        "/",
        "///",
        "http://localhost:8090",
        "https://localhost:8090"
      })
  void testInvalidGceMetadataHostReturnsNull(String invalidHost) {
    TestUtils.stubEndpoint("/computeMetadata/v1/project/project-id", "override-pid");
    GcpMetadataConfig config =
        new GcpMetadataConfig(new EnvVarMock(singletonMap("GCE_METADATA_HOST", invalidHost)));

    assertThatThrownBy(() -> config.openConnection("project/project-id"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining(invalidHost);
    assertThat(config.getProjectId()).isNull();
    verify(0, getRequestedFor(anyUrl()));
  }

  @ParameterizedTest
  @ValueSource(strings = {"http://localhost:0/", "http://localhost:99999/", "file:///etc/passwd"})
  void testInvalidBaseUrlReturnsNull(String invalidUrl) {
    GcpMetadataConfig config = new GcpMetadataConfig(invalidUrl);

    assertThatThrownBy(() -> config.openConnection("project/project-id"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining(invalidUrl);
    assertThat(config.getProjectId()).isNull();
  }

  @Test
  void testMetadataBaseUrlResolvedLazilyAndCached() {
    TestUtils.stubEndpoint("/computeMetadata/v1/project/project-id", "lazy-pid");
    TestUtils.stubEndpoint("/computeMetadata/v1/instance/id", "lazy-instance");
    AtomicInteger envReads = new AtomicInteger();
    EnvironmentVariables envVars =
        key -> {
          envReads.incrementAndGet();
          return "GCE_METADATA_HOST".equals(key) ? "localhost:8090" : null;
        };

    GcpMetadataConfig config = new GcpMetadataConfig(envVars);
    assertThat(envReads.get()).isEqualTo(0);

    assertThat(config.getProjectId()).isEqualTo("lazy-pid");
    assertThat(envReads.get()).isEqualTo(1);

    assertThat(config.getInstanceId()).isEqualTo("lazy-instance");
    assertThat(envReads.get()).isEqualTo(1);
  }

  @Test
  void testInvalidMetadataBaseUrlResolvedLazilyAndCached() {
    AtomicInteger envReads = new AtomicInteger();
    EnvironmentVariables envVars =
        key -> {
          envReads.incrementAndGet();
          return "GCE_METADATA_HOST".equals(key) ? "http://localhost:8090" : null;
        };

    GcpMetadataConfig config = new GcpMetadataConfig(envVars);
    assertThat(envReads.get()).isEqualTo(0);

    assertThat(config.getProjectId()).isNull();
    assertThat(config.getInstanceId()).isNull();
    assertThat(envReads.get()).isEqualTo(1);
    verify(0, getRequestedFor(anyUrl()));
  }

  @Test
  void testRedirectIsNotFollowed() {
    stubFor(
        get(urlEqualTo("/project/project-id"))
            .willReturn(
                aResponse()
                    .withStatus(302)
                    .withHeader("Location", "http://localhost:8090/redirected")));
    stubFor(
        get(urlEqualTo("/redirected"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Metadata-Flavor", "Google")
                    .withBody("redirected-pid")));

    GcpMetadataConfig config = new GcpMetadataConfig("http://localhost:8090/");
    assertThat(config.getProjectId()).isNull();
    verify(0, getRequestedFor(urlEqualTo("/redirected")));
  }

  @Test
  void testInvalidGceMetadataHostLogsWarning() {
    GcpMetadataConfig config =
        new GcpMetadataConfig(
            new EnvVarMock(singletonMap("GCE_METADATA_HOST", "http://localhost:8090")));

    assertThat(config.getProjectId()).isNull();
    assertThat(logs.getEvents())
        .anySatisfy(event -> {
          assertThat(event.getLevel()).isEqualTo(Level.WARN);
          assertThat(event.getMessage()).contains("GCP resource detection disabled");
          assertThat(event.getThrowable().getMessage())
              .contains("http://http://localhost:8090/computeMetadata/v1/");
        });
  }
}
