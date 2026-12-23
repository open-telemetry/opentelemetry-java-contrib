/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.contrib.sampler.cel;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;

/** Serves requests until stdin is closed. */
public final class TestApp {

  static final String PORT_PREFIX = "Listening on port ";

  @SuppressWarnings("SystemOut")
  public static void main(String[] args) throws IOException {
    HttpServer server =
        HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    for (String path : new String[] {"/healthcheck", "/hello"}) {
      server.createContext(
          path,
          exchange -> {
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
          });
    }
    server.start();
    System.out.println(PORT_PREFIX + server.getAddress().getPort());

    while (System.in.read() != -1) {}
    server.stop(0);
  }

  private TestApp() {}
}
