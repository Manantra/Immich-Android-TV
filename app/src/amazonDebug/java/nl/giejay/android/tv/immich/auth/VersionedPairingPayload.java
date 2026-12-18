package nl.giejay.android.tv.immich.auth;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import okhttp3.HttpUrl;
import nl.giejay.android.tv.immich.api.ImmichHttpsPolicy;

/** Review-only parser. Not wired to QR sessions, network, or account storage. */
final class VersionedPairingPayload {
    static final String VERSION = "IMTV-PAYLOAD-1";
    static final int MAX_BYTES = VERSION.length() + 2 + 512 + 128;

    static final class Credentials {
        private final String server, key;
        private Credentials(String server, String key) {
            this.server = server;
            this.key = key;
        }
        String server() { return server; }
        String key() { return key; }
        @Override public String toString() { return "Credentials[redacted]"; }
    }

    static Credentials decode(byte[] input) {
        if (input == null || input.length > MAX_BYTES || input.length < VERSION.length() + 2) return null;
        int first = -1, second = -1;
        for (int i = 0; i < input.length; i++) {
            int b = input[i] & 255;
            if (b == 10) {
                if (first < 0) first = i;
                else if (second < 0) second = i;
                else return null;
            } else if (b < 33 || b > 126) return null;
        }
        if (first != VERSION.length() || second <= first || second - first - 1 > 512) return null;
        if (!VERSION.equals(new String(input, 0, first, StandardCharsets.US_ASCII))) return null;
        int keyLength = input.length - second - 1;
        if (keyLength < 16 || keyLength > 128) return null;
        String server = new String(input, first + 1, second - first - 1, StandardCharsets.US_ASCII);
        String key = new String(input, second + 1, keyLength, StandardCharsets.US_ASCII);
        if (!key.matches("[A-Za-z0-9_-]{16,128}") || !ImmichHttpsPolicy.Companion.validKey(key)) return null;
        if (!canonicalServer(server)) return null;
        return new Credentials(server, key);
    }

    private static boolean canonicalServer(String server) {
        if (!server.startsWith("https://") || server.indexOf('%') >= 0 ||
            server.indexOf('\\') >= 0 || server.indexOf('@') >= 0 ||
            server.indexOf('?') >= 0 || server.indexOf('#') >= 0) return false;
        final URI uri;
        try { uri = new URI(server); } catch (java.net.URISyntaxException e) { return false; }
        String host = uri.getHost();
        if (host == null || !host.matches("[a-z0-9.-]{1,253}") || !validHost(host)) return false;
        int port = uri.getPort();
        if (port != -1 && (port < 1 || port > 65535 || port == 443)) return false;
        String authority = host + (port == -1 ? "" : ":" + port);
        if (!authority.equals(uri.getRawAuthority())) return false;
        String path = uri.getRawPath();
        if (!path.isEmpty()) {
            if (!path.matches("(/[A-Za-z0-9._~-]+)+")) return false;
            for (String segment : path.substring(1).split("/")) {
                if (segment.equals(".") || segment.equals("..")) return false;
            }
            String lower = path.toLowerCase(Locale.ROOT);
            if (lower.endsWith("/api") || lower.endsWith("/auth/login") || lower.endsWith("/auth/register")) return false;
        }
        HttpUrl url = ImmichHttpsPolicy.Companion.validatedServer(server);
        if (url == null || !url.host().equals(host)) return false;
        String expected = url.toString();
        if (path.isEmpty()) expected = expected.substring(0, expected.length() - 1);
        return server.equals(expected);
    }

    private static boolean validHost(String host) {
        if (host.matches("[0-9.]+")) {
            String[] parts = host.split("\\.", -1);
            if (parts.length != 4) return false;
            for (String part : parts) {
                if (!part.matches("0|[1-9][0-9]{0,2}") || Integer.parseInt(part) > 255) return false;
            }
            return true;
        }
        String[] parts = host.split("\\.", -1);
        for (String part : parts) {
            if (!part.matches("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")) return false;
        }
        String last = parts[parts.length - 1];
        // Exclude numeric-ending and hex-style shorthand hosts; avoid URL parser differences.
        return last.matches(".*[a-z].*") && !last.matches("0x[0-9a-f]+");
    }
}
