package dev.tkkr.moonbase.placeholder;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;

class PlaceholderProtocolTest {
    @Test
    void boundsAndCorrelatesValuesFromIndividualTokens() throws Exception {
        UUID requestId = UUID.randomUUID();
        var paper = PlaceholderToken.parse("%player_name%");
        var fabric = PlaceholderToken.parse("%player:displayname%");
        var mini = PlaceholderToken.parse("<example_name:'Sender'>");
        byte[] response = PlaceholderProtocol.resolve(PlaceholderProtocol.request(requestId, List.of(paper, fabric, mini)),
                token -> switch (token.provider()) {
                    case PAPI -> "OriginSender";
                    case FABRIC -> null;
                    case MINI -> "x".repeat(PlaceholderProtocol.MAX_VALUE_LENGTH + 1);
                });

        assertEquals(new PlaceholderProtocol.Response(requestId, Map.of(paper.text(), "OriginSender")),
                PlaceholderProtocol.readResponse(response));
        assertFalse(PlaceholderProtocol.matches(new byte[]{1, 0}));
        assertEquals("player.displayname", fabric.permissionName());
        assertEquals("example_name", mini.permissionName());
        assertNull(PlaceholderToken.parse("<example_name:'<click:run_command:/op>'>"));
    }

    @Test
    void refusesToInvokeProvidersForMalformedRequests() {
        UUID id = UUID.randomUUID();
        var token = PlaceholderToken.parse("%player_name%");
        byte[] repeated = PlaceholderProtocol.request(id, List.of(token, token));
        byte[] request = PlaceholderProtocol.request(id, List.of(token));
        byte[] trailing = Arrays.copyOf(request, request.length + 1);

        assertThrows(IOException.class, () -> PlaceholderProtocol.resolve(trailing,
                ignored -> fail("Provider called for trailing request data")));
        assertThrows(IOException.class, () -> PlaceholderProtocol.resolve(repeated,
                ignored -> fail("Provider called for duplicate tokens")));
        assertThrows(IOException.class, () -> PlaceholderProtocol.readResponse(request));
    }
}
