/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.contrib.resourceproviders;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.AssertionsForClassTypes.assertThat;
import static org.junit.jupiter.api.Named.named;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ParseBuddyTest {

  private static final String webXmlContent =
      "<web-app><display-name>goats</display-name></web-app>";

  @SuppressWarnings("NonFinalStaticField")
  private static Path externalEntityFile;

  @SuppressWarnings("NonFinalStaticField")
  private static Path externalDtdFile;

  final Path path = Paths.get("dir/");
  final Path webXml = Paths.get("dir/WEB-INF/web.xml");
  final Path applicationXml = Paths.get("dir/META-INF/application.xml");
  final InputStream webXmlStream = toStream(webXmlContent);
  final InputStream appXmlStream =
      toStream("<application><display-name>piglet</display-name></application>");

  @Mock private AppServer appServer;
  @Mock private ParseBuddy.Filesystem filesystem;

  @BeforeAll
  static void setUp(@TempDir Path tempDir) throws IOException {
    externalEntityFile = Files.createTempFile(tempDir, "external-entity", ".txt");
    Files.write(externalEntityFile, "unexpected".getBytes(UTF_8));
    externalDtdFile = Files.createTempFile(tempDir, "external-dtd", ".dtd");
    Files.write(externalDtdFile, "this is not a valid DTD".getBytes(UTF_8));
  }

  private static InputStream toStream(String content) {
    return new ByteArrayInputStream(content.getBytes(UTF_8));
  }

  @ParameterizedTest
  @MethodSource("providesWebXml")
  void explodedApp_war(String webXmlContent) throws Exception {
    when(filesystem.isRegularFile(webXml)).thenReturn(true);
    when(filesystem.newInputStream(webXml)).thenReturn(toStream(webXmlContent));
    when(appServer.isValidResult(path, "goats")).thenReturn(true);

    ParseBuddy parseBuddy = new ParseBuddy(appServer, filesystem);

    String result = parseBuddy.handleExplodedApp(path);
    assertThat(result).isEqualTo("goats");
  }

  static Stream<Arguments> providesWebXml() {
    return Stream.of(
        Arguments.of(named("palin", webXmlContent)),
        Arguments.of(
            named(
                "dtd",
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                    + "<!DOCTYPE web-app PUBLIC \"-//Sun Microsystems, Inc.//DTD Web Application 2.3//EN\" \"http://java.sun.com/dtd/web-app_2_3.dtd\">\n"
                    + webXmlContent)),
        Arguments.of(
            named(
                "schema",
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                    + "<web-app xmlns=\"http://xmlns.jcp.org/xml/ns/javaee\"\n"
                    + "    xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\"\n"
                    + "    xsi:schemaLocation=\"http://xmlns.jcp.org/xml/ns/javaee http://xmlns.jcp.org/xml/ns/javaee/web-app_3_1.xsd\"\n"
                    + "    id=\"WebApp_ID\" version=\"3.1\">\n"
                    + webXmlContent.replace("<web-app>", ""))),
        Arguments.of(
            named(
                "external entity",
                "<!DOCTYPE web-app [<!ENTITY external SYSTEM \""
                    + externalEntityFile.toUri().toASCIIString()
                    + "\">]>"
                    + "<web-app><display-name>&external;goats</display-name></web-app>")),
        Arguments.of(
            named(
                "external parameter entity",
                "<!DOCTYPE web-app [<!ENTITY % definitions SYSTEM \""
                    + externalDtdFile.toUri().toASCIIString()
                    + "\">%definitions;]>"
                    + webXmlContent)));
  }

  @Test
  void explodedApp_malformedWarXml() throws Exception {
    InputStream stream = new ByteArrayInputStream("<asdfasedsafj9j9asj98/////app>".getBytes(UTF_8));

    when(filesystem.isRegularFile(webXml)).thenReturn(true);
    when(filesystem.newInputStream(webXml)).thenReturn(stream);

    ParseBuddy parseBuddy = new ParseBuddy(appServer, filesystem);

    String result = parseBuddy.handleExplodedApp(path);
    assertThat(result).isNull();
  }

  @Test
  void explodedApp_ear() throws Exception {

    when(filesystem.isRegularFile(webXml)).thenReturn(false);
    when(filesystem.isRegularFile(applicationXml)).thenReturn(true);
    when(filesystem.newInputStream(applicationXml)).thenReturn(appXmlStream);
    when(appServer.supportsEar()).thenReturn(true);
    when(appServer.isValidResult(path, "piglet")).thenReturn(true);

    ParseBuddy parseBuddy = new ParseBuddy(appServer, filesystem);

    String result = parseBuddy.handleExplodedApp(path);
    assertThat(result).isEqualTo("piglet");
  }

  @Test
  void packagedWar() throws Exception {
    Path warFile = Paths.get("/path/to/amaze.war");

    ZipFile zipFile = mock(ZipFile.class);
    ZipEntry zipEntry = mock(ZipEntry.class);

    when(zipFile.getEntry("WEB-INF/web.xml")).thenReturn(zipEntry);
    when(appServer.isValidResult(warFile, "goats")).thenReturn(true);
    when(filesystem.openZipFile(warFile)).thenReturn(zipFile);
    when(zipFile.getInputStream(zipEntry)).thenReturn(webXmlStream);

    ParseBuddy parseBuddy = new ParseBuddy(appServer, filesystem);

    String result = parseBuddy.handlePackagedWar(warFile);
    assertThat(result).isEqualTo("goats");
  }

  @Test
  void handlePackagedThrows() throws Exception {
    Path warFile = Paths.get("/path/to/amaze.war");

    when(filesystem.openZipFile(warFile)).thenThrow(new IOException("boom"));

    ParseBuddy parseBuddy = new ParseBuddy(appServer, filesystem);

    String result = parseBuddy.handlePackagedWar(warFile);
    assertThat(result).isNull();
  }

  @Test
  void packagedEar() throws Exception {
    Path earFile = Paths.get("/path/to/amaze.ear");

    ZipFile zipFile = mock(ZipFile.class);
    ZipEntry zipEntry = mock(ZipEntry.class);

    when(zipFile.getEntry("META-INF/application.xml")).thenReturn(zipEntry);
    when(appServer.isValidResult(earFile, "piglet")).thenReturn(true);
    when(filesystem.openZipFile(earFile)).thenReturn(zipFile);
    when(zipFile.getInputStream(zipEntry)).thenReturn(appXmlStream);

    ParseBuddy parseBuddy = new ParseBuddy(appServer, filesystem);

    String result = parseBuddy.handlePackagedEar(earFile);
    assertThat(result).isEqualTo("piglet");
  }
}
