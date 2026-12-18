package dev.tkkr.moonbase.utility;

/** Lifetime vanilla counters on the current game server. */
public record PlayerStats(int deaths, int kills, int mobs, long metres, int jumps) {
    public record Sample(long idleMillis, PlayerStats stats) {
        public String encode() {
            return idleMillis + " " + stats.deaths + " " + stats.kills + " " + stats.mobs + " "
                    + stats.metres + " " + stats.jumps;
        }

        public static Sample decode(String value) {
            String[] fields = value.split(" ");
            if (fields.length != 6) {
                throw new IllegalArgumentException("Malformed player sample");
            }
            long idle = Long.parseLong(fields[0]);
            if (idle < 0) {
                throw new IllegalArgumentException("Negative idle duration");
            }
            return new Sample(idle, new PlayerStats(Integer.parseInt(fields[1]), Integer.parseInt(fields[2]),
                    Integer.parseInt(fields[3]), Long.parseLong(fields[4]), Integer.parseInt(fields[5])));
        }
    }
}
