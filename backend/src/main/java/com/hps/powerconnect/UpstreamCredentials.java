package com.hps.powerconnect;

import java.net.URI;
import java.net.http.HttpRequest;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Server-provisioned service credentials, independent of APIM administrator sessions. */
@Component
class UpstreamCredentials {
  private final String mode;
  private final String configuredOrigin;
  private final String token;

  UpstreamCredentials(
      @Value("${apim.upstream-auth.mode:none}") String mode,
      @Value("${apim.upstream-auth.origin:}") String configuredOrigin,
      @Value("${apim.upstream-auth.token:}") String token) {
    this.mode = mode;
    this.configuredOrigin = configuredOrigin;
    this.token = token;
  }

  void apply(HttpRequest.Builder request, URI target) {
    if ("none".equals(mode)) return;
    try {
      if (!"bearer".equals(mode)
          || token == null
          || token.isEmpty()
          || token.length() > 16384
          || !token.matches("[A-Za-z0-9._~+/\\-]+=*")) throw new IllegalArgumentException();
      Origin permitted = origin(URI.create(configuredOrigin), true);
      Origin actual = origin(target, false);
      if (!permitted.equals(actual)
          || (!"https".equals(actual.scheme()) && !isLoopback(actual.host())))
        throw new IllegalArgumentException();
    } catch (RuntimeException invalid) {
      // URI/header exceptions can contain their input. Never retain them as causes or messages.
      throw new ApiException(
          HttpStatus.SERVICE_UNAVAILABLE,
          "UPSTREAM_AUTH_UNAVAILABLE",
          "Upstream authentication is not configured for this service.");
    }
    // Call only after inbound Authorization and connection-nominated headers are stripped.
    request.setHeader("Authorization", "Bearer " + token);
  }

  private static Origin origin(URI uri, boolean originOnly) {
    String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
    if ((!"https".equals(scheme) && !"http".equals(scheme))
        || uri.getHost() == null
        || uri.getRawUserInfo() != null
        || uri.getRawFragment() != null
        || (originOnly
            && (uri.getRawQuery() != null
                || !(uri.getRawPath().isEmpty() || "/".equals(uri.getRawPath())))))
      throw new IllegalArgumentException();
    int port = uri.getPort() == -1 ? ("https".equals(scheme) ? 443 : 80) : uri.getPort();
    if (port < 1 || port > 65535) throw new IllegalArgumentException();
    return new Origin(scheme, uri.getHost().toLowerCase(Locale.ROOT), port);
  }

  private static boolean isLoopback(String host) {
    if ("localhost".equals(host) || "::1".equals(host) || "[::1]".equals(host)) return true;
    String[] octets = host.split("\\.");
    if (octets.length != 4 || !"127".equals(octets[0])) return false;
    for (String octet : octets)
      if (!octet.matches("[0-9]{1,3}") || Integer.parseInt(octet) > 255) return false;
    return true;
  }

  private record Origin(String scheme, String host, int port) {}
}
