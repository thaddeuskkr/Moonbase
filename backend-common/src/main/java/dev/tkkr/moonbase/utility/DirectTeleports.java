package dev.tkkr.moonbase.utility;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/** Applies consistent target, visibility and opt-out rules on standalone servers and proxies. */
public final class DirectTeleports {
    public static final Set<String> COMMANDS = Set.of("tp", "tpo", "tphere", "tpohere", "tpall");

    public enum Rejection {
        USAGE, NO_PERMISSION, UNAVAILABLE
    }

    private DirectTeleports() {
    }

    public static <P> void execute(P sender, String command, String[] args, Collection<P> online,
                                   Function<String, P> find, BiPredicate<P, P> visible, Predicate<P> optedOut,
                                   boolean moveOther, BiConsumer<P, P> move, Consumer<Rejection> rejected) {
        if (command.equals("tpall")) {
            if (args.length > 1) {
                rejected.accept(Rejection.USAGE);
                return;
            }
            P destination = args.length == 0 ? sender : find.apply(args[0]);
            if (destination == null) {
                rejected.accept(Rejection.UNAVAILABLE);
                return;
            }
            List<P> movers = online.stream().filter(player -> !player.equals(destination)
                    && visible.test(sender, player) && visible.test(player, destination)
                    && !optedOut.test(player) && (destination.equals(sender) || !optedOut.test(destination))).toList();
            if (movers.isEmpty()) {
                rejected.accept(Rejection.UNAVAILABLE);
            }
            movers.forEach(player -> move.accept(player, destination));
            return;
        }
        boolean here = command.equals("tphere") || command.equals("tpohere");
        boolean override = command.equals("tpo") || command.equals("tpohere");
        if (args.length == 0 || args.length > (here ? 1 : 2)) {
            rejected.accept(Rejection.USAGE);
            return;
        }
        if (args.length == 2 && !moveOther) {
            rejected.accept(Rejection.NO_PERMISSION);
            return;
        }
        P first = find.apply(args[0]);
        P second = args.length == 2 ? find.apply(args[1]) : sender;
        P mover = here || args.length == 2 ? first : second;
        P destination = here || args.length == 2 ? second : first;
        if (mover == null || destination == null || mover.equals(destination) || !visible.test(mover, destination)
                || (!override && ((!mover.equals(sender) && optedOut.test(mover))
                || (!destination.equals(sender) && optedOut.test(destination))))) {
            rejected.accept(Rejection.UNAVAILABLE);
            return;
        }
        move.accept(mover, destination);
    }
}
