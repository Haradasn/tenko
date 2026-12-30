package io.github.haradasn.tenko;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** ntfy でスマホに知らせる。 */
public final class Ntfy {

    private final URI server;
    private final String topic;
    private final HttpClient http =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final ObjectMapper json = new ObjectMapper();

    private Ntfy(URI server, String topic) {
        this.server = server;
        this.topic = topic;
    }

    /**
     * @param url トピックの URL。例: {@code https://ntfy.sh/推測されにくい名前}
     * @throws IllegalArgumentException URL の形が違うとき。トピック名は合言葉と同じなので、メッセージには入れない
     */
    public static Ntfy of(String url) {
        URI uri;
        try {
            uri = URI.create(url.strip());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("TENKO_NTFY_URL の形が正しくありません");
        }
        String path = uri.getPath();
        boolean http = "https".equals(uri.getScheme()) || "http".equals(uri.getScheme());
        if (!http || uri.getHost() == null || path == null || !path.matches("/[A-Za-z0-9_-]{1,64}")) {
            throw new IllegalArgumentException("TENKO_NTFY_URL は https://ntfy.sh/トピック名 の形で書きます");
        }
        return new Ntfy(uri.resolve("/"), path.substring(1));
    }

    /** @throws IOException 届けられなかったとき */
    public void send(Alerts.Message message) throws IOException, InterruptedException {
        // 見出しに日本語を使えるよう、ヘッダーではなく JSON で送る
        String body = json.writeValueAsString(json.createObjectNode()
                .put("topic", topic)
                .put("title", message.title())
                .put("message", message.body()));
        HttpRequest request = HttpRequest.newBuilder(server)
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        int status = http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
        if (status != 200) {
            throw new IOException("ntfy が %d を返しました".formatted(status));
        }
    }
}
