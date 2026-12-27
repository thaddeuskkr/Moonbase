package dev.tkkr.moonbase.utility;

/** Lifetime vanilla counters on the current game server. */
public record PlayerStats(int deaths, int kills, int mobs, long metres, int jumps) {
    /** Compact representation for the last public sample on the recorded backend. */
    public String encode() {
        return deaths + " " + kills + " " + mobs + " " + metres + " " + jumps;
    }

    public static PlayerStats decode(String value) {
        return value == null ? null : Sample.decode("0 " + value).stats();
    }

    /** The optional marker reports movement input during AFK, never inferred from native idle time. */
    public record Sample(long idleMillis, PlayerStats stats, boolean moved) {
        public String encode() {
            return idleMillis + " " + stats.encode() + (moved ? " moved" : "");
        }

        public static Sample decode(String value) {
            String[] fields = value.split(" ");
            boolean moved = fields.length == 7 && fields[6].equals("moved");
            if (fields.length != 6 && !moved) {
                throw new IllegalArgumentException("Malformed player sample");
            }
            long idle = Long.parseLong(fields[0]);
            if (idle < 0) {
                throw new IllegalArgumentException("Negative idle duration");
            }
            return new Sample(idle, new PlayerStats(Integer.parseInt(fields[1]), Integer.parseInt(fields[2]),
                    Integer.parseInt(fields[3]), Long.parseLong(fields[4]), Integer.parseInt(fields[5])), moved);
        }
    }
}
