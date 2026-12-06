package dev.scrubcast.ingestion;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

// Tiny fake of the LL2 upcoming launches endpoint
public class Ll2Stub {

    private final HttpServer server;
    private final AtomicReference<String> body = new AtomicReference<>("{\"count\":0,\"results\":[]}");
    private final AtomicInteger status = new AtomicInteger(200);
    private final AtomicInteger requests = new AtomicInteger();

    public Ll2Stub() {
        try {
            server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/2.3.0/launches/upcoming/", exchange -> {
            requests.incrementAndGet();
            var bytes = body.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status.get(), bytes.length);
            try (var out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
    }

    public String baseUrl() {
        return "http://localhost:" + server.getAddress().getPort() + "/2.3.0";
    }

    public void respond(int status, String body) {
        this.status.set(status);
        this.body.set(body);
    }

    public int requests() {
        return requests.get();
    }
}
