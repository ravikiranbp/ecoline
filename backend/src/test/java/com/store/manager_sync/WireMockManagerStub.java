package com.store.manager_sync;

import java.nio.charset.StandardCharsets;
import java.util.List;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.stubbing.Scenario;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

/** WireMock-backed stub. Compiled only with the -Pwiremock profile. Response sequences use WireMock scenarios. */
final class WireMockManagerStub implements ManagerStub {
    private final WireMockServer server = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort());

    WireMockManagerStub() {
        server.start();
        reset();
    }

    @Override
    public String apiUrl() {
        return "http://127.0.0.1:" + server.port() + "/api2";
    }

    @Override
    public void putStatuses(int... statuses) {
        server.removeStubsByMetadata(com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath("$.kind",
                com.github.tomakehurst.wiremock.client.WireMock.equalTo("put")));
        server.resetScenarios();
        for (int i = 0; i < statuses.length; i++) {
            var state = i == 0 ? Scenario.STARTED : "put-" + i;
            var stub = put(urlPathMatching("/api2/sales-invoice-form/[0-9a-f-]{36}")).inScenario("put")
                    .whenScenarioStateIs(state).withMetadata(java.util.Map.of("kind", "put"))
                    .willReturn(aResponse().withStatus(statuses[i]));
            server.stubFor(i < statuses.length - 1 ? stub.willSetStateTo("put-" + (i + 1)) : stub);
        }
    }

    @Override
    public void inventoryBodies(String... bodies) {
        server.removeStubsByMetadata(com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath("$.kind",
                com.github.tomakehurst.wiremock.client.WireMock.equalTo("inventory")));
        server.resetScenarios();
        for (int i = 0; i < bodies.length; i++) {
            var state = i == 0 ? Scenario.STARTED : "inventory-" + i;
            var stub = get(urlPathEqualTo("/api2/inventory-items")).inScenario("inventory")
                    .whenScenarioStateIs(state).withMetadata(java.util.Map.of("kind", "inventory"))
                    .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                            .withBody(bodies[i]));
            server.stubFor(i < bodies.length - 1 ? stub.willSetStateTo("inventory-" + (i + 1)) : stub);
        }
    }

    @Override
    public List<Recorded> requests() {
        return server.findAll(anyRequestedFor(anyUrl())).stream()
                .sorted(java.util.Comparator.comparing(request -> request.getLoggedDate()))
                .map(request -> {
                    var url = request.getUrl();
                    int q = url.indexOf('?');
                    return new Recorded(request.getMethod().getName(), q < 0 ? url : url.substring(0, q),
                            q < 0 ? null : url.substring(q + 1), request.getHeader("X-API-KEY"),
                            new String(request.getBody(), StandardCharsets.UTF_8));
                }).toList();
    }

    @Override
    public void reset() {
        server.resetAll();
        putStatuses(200);
        inventoryBodies("{\"inventoryItems\":[]}");
    }

    @Override
    public void close() {
        server.stop();
    }
}
