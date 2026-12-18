package dev.tkkr.moonbase.velocity.command;

import dev.tkkr.moonbase.link.BackendCompatibility;
import dev.tkkr.moonbase.utility.Diagnostics;
import dev.tkkr.moonbase.velocity.link.ConfigAuthority;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DiagnosticCommandTest {
    @Test
    void distinguishesPendingConfigurationStaleContactAndVersionMismatch() {
        var rows = new ArrayList<Map<String, String>>();
        var report = new Diagnostics((key, fallback, values) -> rows.add(values), "Network");
        var info = new BackendCompatibility("fabric", "26.4", Map.of("example", "1"), "1.2.3");
        DiagnosticCommand.backend(report, "ready", new ConfigAuthority.Health(info, 3, true), "1.2.3", true);
        DiagnosticCommand.backend(report, "pending", new ConfigAuthority.Health(info, 0, false), "1.2.3", false);
        DiagnosticCommand.backend(report, "stale", new ConfigAuthority.Health(info, 16, true), "1.2.3", false);
        DiagnosticCommand.backend(report, "older", new ConfigAuthority.Health(info, 1, true), "1.2.4", false);
        DiagnosticCommand.backend(report, "missing", null, "1.2.3", false);
        report.finish();
        assertTrue(rows.get(1).get("value").contains("Linked"));
        assertTrue(rows.get(2).get("value").contains("Settings pending"));
        assertTrue(rows.get(3).get("value").contains("16s ago"));
        assertTrue(rows.get(4).get("value").contains("check versions"));
        assertEquals("No compatibility report", rows.get(5).get("value"));
        assertEquals("4", rows.getLast().get("count"));
    }
}
