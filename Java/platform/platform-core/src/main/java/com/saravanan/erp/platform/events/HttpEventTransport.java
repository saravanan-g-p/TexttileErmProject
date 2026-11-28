package com.saravanan.erp.platform.events;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * Posts each event to every subscriber's {@code /internal/events/v1} endpoint with the shared event token.
 * An event counts as published only when every subscriber answered 2xx; a subscriber that already applied
 * it simply acknowledges the repeat.
 */
public class HttpEventTransport implements EventTransport {

    public static final String TOKEN_HEADER = "X-Erp-Event-Token";
    public static final String PATH = "/internal/events/v1";

    private final List<URI> subscribers;
    private final String token;
    private final HttpClient http;
    private final Duration timeout;

    public HttpEventTransport(List<String> subscriberBaseUrls, String token, Duration timeout) {
        this.subscribers = subscriberBaseUrls.stream()
                .map(String::strip)
                .filter(url -> !url.isEmpty())
                .map(url -> URI.create(url.replaceAll("/+$", "") + PATH))
                .toList();
        this.token = Objects.requireNonNull(token, "token");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        this.http = HttpClient.newBuilder().connectTimeout(timeout).build();
    }

    @Override
    public void publish(String topic, String partitionKey, String payload) throws Exception {
        for (URI subscriber : subscribers) {
            HttpRequest request = HttpRequest.newBuilder(subscriber)
                    .timeout(timeout)
                    .header("Content-Type", "application/json")
                    .header(TOKEN_HEADER, token)
                    .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                throw new IllegalStateException("Subscriber " + subscriber.getHost() + ":" + subscriber.getPort()
                        + " answered " + response.statusCode() + " for " + topic);
            }
        }
    }

    public List<URI> subscribers() {
        return subscribers;
    }
}
