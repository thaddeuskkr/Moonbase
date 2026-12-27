package dev.tkkr.moonbase.velocity.command;

import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.ProxyServer;
import dev.tkkr.moonbase.utility.ActiveAlerts;
import dev.tkkr.moonbase.velocity.config.ResponseKey;
import dev.tkkr.moonbase.velocity.service.NetworkMessageService;
import dev.tkkr.moonbase.velocity.service.ResponseService;

import java.util.List;

record AlertCommand(ProxyServer proxy, ActiveAlerts alerts, NetworkMessageService messages,
                    ResponseService responses) implements SimpleCommand {
    @Override
    public void execute(Invocation invocation) {
        var source = invocation.source();
        var out = responses.dashboard(source::sendMessage);
        var alert = alerts.command(invocation.arguments(), true, out, () -> ServerBroadcastCommand.serverNames(proxy));
        if (alert == null) return;
        for (String server : alert.servers()) {
            if (proxy.getServer(server).isEmpty()) {
                source.sendMessage(responses.message(ResponseKey.SERVER_BROADCAST_UNKNOWN_SERVER,
                        ResponseService.text("server", server)));
                return;
            }
        }
        messages.alert(source, alert).whenComplete((id, error) -> {
            if (error == null) ActiveAlerts.confirm(alert, id, out);
            else source.sendMessage(responses.deliveryFailure(error, ResponseKey.BROADCAST_FAILED));
        });
    }

    @Override
    public List<String> suggest(Invocation invocation) {
        String[] args = invocation.arguments();
        if (args.length != 2) return List.of();
        if (args[0].equalsIgnoreCase("stop")) return alerts.ids();
        if (args[0].equalsIgnoreCase("server")) {
            return ServerBroadcastCommand.suggestServers(ServerBroadcastCommand.serverNames(proxy), args[1]);
        }
        return List.of();
    }
}
