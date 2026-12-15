/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.contrib.gcp.resource;

import static java.util.logging.Level.FINE;
import static java.util.logging.Level.WARNING;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.annotation.Nullable;

/**
 * Retrieves Google Cloud project-id and a limited set of instance attributes from Metadata server.
 *
 * @see <a href= "https://cloud.google.com/compute/docs/storing-retrieving-metadata">
 *     https://cloud.google.com/compute/docs/storing-retrieving-metadata</a>
 */
final class GcpMetadataConfig {
  static final GcpMetadataConfig DEFAULT_INSTANCE = new GcpMetadataConfig();

  private static final Logger LOGGER = Logger.getLogger(GcpMetadataConfig.class.getName());

  private static final String DEFAULT_METADATA_HOST = "metadata.google.internal";
  private static final String METADATA_PATH = "/computeMetadata/v1/";
  private static final String GCE_METADATA_HOST_ENV = "GCE_METADATA_HOST";
  // GKE's metadata server can take a few seconds to start accepting requests on a new Pod, so
  // use 2s connect / 5s read timeouts (matching the Go and Python OTel GCP resource detectors).
  private static final int DEFAULT_CONNECT_TIMEOUT_MS = 2_000;
  private static final int DEFAULT_READ_TIMEOUT_MS = 5_000;
  private static final int MAX_METADATA_VALUE_CHARS = 4096;
  // Format described in:
  // https://cloud.google.com/compute/docs/instance-groups/getting-info-about-migs#checking_if_a_vm_instance_is_part_of_a_mig
  private static final Pattern CREATED_BY_MIG_PATTERN =
      Pattern.compile("^projects/[^/]+/(zones|regions)/([^/]+)/instanceGroupManagers/([^/]+)$");

  @Nullable private final EnvironmentVariables environmentVariables;
  private final int connectTimeoutMs;
  private final int readTimeoutMs;
  private final Map<String, String> cachedAttributes = new ConcurrentHashMap<>();
  private final Object urlLock = new Object();
  private volatile boolean urlResolved;
  @Nullable private String url;

  private GcpMetadataConfig() {
    this(EnvironmentVariables.DEFAULT_INSTANCE);
  }

  // Visible for testing
  GcpMetadataConfig(EnvironmentVariables environmentVariables) {
    this.environmentVariables = environmentVariables;
    this.connectTimeoutMs = DEFAULT_CONNECT_TIMEOUT_MS;
    this.readTimeoutMs = DEFAULT_READ_TIMEOUT_MS;
  }

  // For testing only
  GcpMetadataConfig(String url) {
    this(url, DEFAULT_CONNECT_TIMEOUT_MS, DEFAULT_READ_TIMEOUT_MS);
  }

  // For testing only
  GcpMetadataConfig(@Nullable String url, int connectTimeoutMs, int readTimeoutMs) {
    this.environmentVariables = null;
    this.connectTimeoutMs = connectTimeoutMs;
    this.readTimeoutMs = readTimeoutMs;
    this.url = url;
    this.urlResolved = true;
  }

  // Returns null on failure to retrieve from metadata server
  String getProjectId() {
    return getAttribute("project/project-id");
  }

  /**
   * Method to extract cloud availability zone from the metadata server.
   *
   * <p>Example response: projects/640212054955/zones/australia-southeast1-a
   *
   * <p>Example zone: australia-southeast1-a
   *
   * @return the extracted zone from the metadata server response or null in case of failure to
   *     retrieve from metadata server.
   */
  String getZone() {
    String zone = getAttribute("instance/zone");
    if (zone != null && zone.contains("/")) {
      zone = zone.substring(zone.lastIndexOf('/') + 1);
    }
    return zone;
  }

  /**
   * Use this method only when the region cannot be parsed from the zone. Known use-cases of this
   * method involve detecting region in GAE standard environment.
   *
   * <p>Example response: projects/5689182099321/regions/us-central1.
   *
   * @return the retrieved region or null in case of failure to retrieve from metadata server
   */
  String getRegion() {
    String region = getAttribute("instance/region");
    if (region != null && region.contains("/")) {
      region = region.substring(region.lastIndexOf('/') + 1);
    }
    return region;
  }

  /**
   * Use this method to parse region from zone.
   *
   * <p>Example region: australia-southeast1
   *
   * @return parsed region from the zone, if zone is not found or is invalid, this method returns
   *     null.
   */
  @Nullable
  String getRegionFromZone() {
    String region = null;
    String zone = getZone();
    if (zone != null && !zone.isEmpty()) {
      // Parsing required to scope up to a region
      String[] splitArr = zone.split("-");
      if (splitArr.length > 2) {
        region = String.join("-", splitArr[0], splitArr[1]);
      }
    }
    return region;
  }

  // Example response: projects/640212054955/machineTypes/e2-medium
  String getMachineType() {
    String machineType = getAttribute("instance/machine-type");
    if (machineType != null && machineType.contains("/")) {
      machineType = machineType.substring(machineType.lastIndexOf('/') + 1);
    }
    return machineType;
  }

  // Returns null on failure to retrieve from metadata server
  String getInstanceId() {
    return getAttribute("instance/id");
  }

  // Returns null on failure to retrieve from metadata server
  String getClusterName() {
    return getAttribute("instance/attributes/cluster-name");
  }

  // Returns null on failure to retrieve from metadata server
  String getClusterLocation() {
    return getAttribute("instance/attributes/cluster-location");
  }

  // Returns null on failure to retrieve from metadata server
  String getInstanceHostName() {
    return getAttribute("instance/hostname");
  }

  // Returns null on failure to retrieve from metadata server
  String getInstanceName() {
    return getAttribute("instance/name");
  }

  // Returns null on failure to retrieve from metadata server
  String getCreatedBy() {
    return getAttribute("instance/attributes/created-by");
  }

  /**
   * Parses the managed instance group (MIG) name from the {@code instance/attributes/created-by}
   * metadata attribute.
   *
   * <p>Example response: {@code
   * projects/123456789/zones/us-central1-a/instanceGroupManagers/my-mig}
   *
   * @return parsed MIG name, or null if the instance was not created by a MIG.
   */
  @Nullable
  String getMigNameFromCreatedBy() {
    Matcher matcher = matchCreatedByMig();
    return matcher != null ? matcher.group(3) : null;
  }

  /**
   * Parses the managed instance group (MIG) zone from the {@code instance/attributes/created-by}
   * metadata attribute for zonal MIGs.
   *
   * @return parsed MIG zone, or null if the instance was not created by a zonal MIG.
   */
  @Nullable
  String getMigZoneFromCreatedBy() {
    Matcher matcher = matchCreatedByMig();
    return matcher != null && "zones".equals(matcher.group(1)) ? matcher.group(2) : null;
  }

  /**
   * Parses the managed instance group (MIG) region from the {@code instance/attributes/created-by}
   * metadata attribute for regional MIGs.
   *
   * @return parsed MIG region, or null if the instance was not created by a regional MIG.
   */
  @Nullable
  String getMigRegionFromCreatedBy() {
    Matcher matcher = matchCreatedByMig();
    return matcher != null && "regions".equals(matcher.group(1)) ? matcher.group(2) : null;
  }

  @Nullable
  private Matcher matchCreatedByMig() {
    String createdBy = getCreatedBy();
    if (createdBy == null) {
      return null;
    }
    Matcher matcher = CREATED_BY_MIG_PATTERN.matcher(createdBy);
    return matcher.matches() ? matcher : null;
  }

  // Returns null on failure to retrieve from metadata server
  private String getAttribute(String attributeName) {
    return cachedAttributes.computeIfAbsent(attributeName, this::fetchAttribute);
  }

  // Return the attribute received at <attributeName> relative path or null on
  // failure
  @Nullable
  private String fetchAttribute(String attributeName) {
    if (getMetadataBaseUrl() == null) {
      return null;
    }
    HttpURLConnection connection = null;
    try {
      connection = openConnection(attributeName);
      if (connection.getResponseCode() == 200
          && "Google".equals(connection.getHeaderField("Metadata-Flavor"))) {
        InputStream input = connection.getInputStream();
        try (BufferedReader reader =
            new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
          char[] buffer = new char[MAX_METADATA_VALUE_CHARS];
          int total = 0;
          for (int n;
              total < buffer.length
                  && (n = reader.read(buffer, total, buffer.length - total)) != -1; ) {
            total += n;
          }
          String value = new String(buffer, 0, total).trim();
          return value.isEmpty() ? null : value;
        }
      }
    } catch (IOException | IllegalArgumentException e) {
      LOGGER.log(FINE, e, () -> "Failed to fetch GCP metadata attribute: " + attributeName);
    } finally {
      if (connection != null) {
        connection.disconnect();
      }
    }
    return null;
  }

  // Visible for testing
  HttpURLConnection openConnection(String attributeName) throws IOException {
    String baseUrl = getMetadataBaseUrl();
    if (baseUrl == null) {
      throw new IllegalArgumentException("Metadata server URL is not configured");
    }
    URI uri = URI.create(baseUrl + attributeName);
    String scheme = uri.getScheme();
    String host = uri.getHost();
    int port = uri.getPort();
    if ((!"http".equals(scheme) && !"https".equals(scheme))
        || host == null
        || host.isEmpty()
        || (port != -1 && (port < 1 || port > 65535))) {
      throw new IllegalArgumentException("Invalid metadata URI");
    }
    URL url = uri.toURL();
    HttpURLConnection connection = (HttpURLConnection) url.openConnection();
    connection.setConnectTimeout(connectTimeoutMs);
    connection.setReadTimeout(readTimeoutMs);
    connection.setRequestProperty("Metadata-Flavor", "Google");
    return connection;
  }

  @Nullable
  private String getMetadataBaseUrl() {
    if (!urlResolved) {
      synchronized (urlLock) {
        if (!urlResolved) {
          url = environmentVariables != null ? resolveMetadataBaseUrl(environmentVariables) : null;
          urlResolved = true;
        }
      }
    }
    return url;
  }

  @Nullable
  private static String resolveMetadataBaseUrl(EnvironmentVariables environmentVariables) {
    String host = environmentVariables.get(GCE_METADATA_HOST_ENV);
    if (host == null) {
      return "http://" + DEFAULT_METADATA_HOST + METADATA_PATH;
    }
    String trimmed = host.trim();
    if (trimmed.isEmpty()) {
      return "http://" + DEFAULT_METADATA_HOST + METADATA_PATH;
    }
    while (trimmed.endsWith("/") && trimmed.length() > 1) {
      trimmed = trimmed.substring(0, trimmed.length() - 1);
    }
    URI uri;
    try {
      uri = URI.create("http://" + trimmed);
    } catch (IllegalArgumentException e) {
      LOGGER.log(WARNING, "Ignoring invalid GCE_METADATA_HOST environment variable");
      return null;
    }
    String parsedHost = uri.getHost();
    int port = uri.getPort();
    if (parsedHost == null
        || parsedHost.isEmpty()
        || uri.getRawUserInfo() != null
        || (uri.getRawPath() != null && !uri.getRawPath().isEmpty())
        || uri.getRawQuery() != null
        || uri.getRawFragment() != null
        || (port != -1 && (port < 1 || port > 65535))) {
      LOGGER.log(WARNING, "Ignoring invalid GCE_METADATA_HOST environment variable");
      return null;
    }
    String authority = port == -1 ? parsedHost : parsedHost + ":" + port;
    if (!authority.equals(uri.getRawAuthority())) {
      LOGGER.log(WARNING, "Ignoring invalid GCE_METADATA_HOST environment variable");
      return null;
    }
    return "http://" + authority + METADATA_PATH;
  }
}
