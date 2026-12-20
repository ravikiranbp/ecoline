package com.store.manager_sync;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/** Stub on the JDK's built-in HTTP server; runs without extra dependencies. */
final class JdkManagerStub implements ManagerStub {
    private final HttpServer server;
    private final List<Recorded> requests = Collections.synchronizedList(new ArrayList<>());
    private volatile int[] putStatuses = { 200 };
    private volatile String[] inventoryBodies = { "{\"inventoryItems\":[]}" };
    private int putCalls;
    private int inventoryCalls;

    JdkManagerStub() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
        server.createContext("/api2/", this::handle);
        server.start();
    }

    private synchronized void handle(HttpExchange exchange) throws IOException {
        var body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        var uri = exchange.getRequestURI();
        requests.add(new Recorded(exchange.getRequestMethod(), uri.getPath(), uri.getRawQuery(),
                exchange.getRequestHeaders().getFirst("X-API-KEY"), body));
        int status;
        String response = "";
        if ("PUT".equals(exchange.getRequestMethod()) && uri.getPath().startsWith("/api2/sales-invoice-form/")) {
            status = putStatuses[Math.min(putCalls++, putStatuses.length - 1)];
        } else if ("GET".equals(exchange.getRequestMethod()) && uri.getPath().equals("/api2/inventory-items")) {
            status = 200;
            response = inventoryBodies[Math.min(inventoryCalls++, inventoryBodies.length - 1)];
        } else {
            status = 404;
        }
        var bytes = response.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    @Override
    public String apiUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/api2";
    }

    @Override
    public synchronized void putStatuses(int... statuses) {
        putStatuses = statuses.clone();
        putCalls = 0;
    }

    @Override
    public synchronized void inventoryBodies(String... bodies) {
        inventoryBodies = bodies.clone();
        inventoryCalls = 0;
    }

    @Override
    public List<Recorded> requests() {
        return List.copyOf(requests);
    }

    @Override
    public synchronized void reset() {
        requests.clear();
        putStatuses(200);
        inventoryBodies("{\"inventoryItems\":[]}");
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
