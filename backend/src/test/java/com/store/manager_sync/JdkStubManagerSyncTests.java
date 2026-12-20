package com.store.manager_sync;

import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Runs the Manager sync scenarios against the JDK built-in HTTP server. Requires EUROLINE_PG_TEST=true. */
@EnabledIfEnvironmentVariable(named = "EUROLINE_PG_TEST", matches = "true")
class JdkStubManagerSyncTests extends ManagerSyncScenarioTests {
    static final ManagerStub STUB = new JdkManagerStub();
    static final String SCHEMA = newSchema();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        register(registry, STUB, SCHEMA);
    }

    @Override
    ManagerStub stub() {
        return STUB;
    }

    @Override
    String schema() {
        return SCHEMA;
    }
}
