/** Vérifie les lignes acceptées et refusées par Protocol. */
public final class ProtocolTest {
    private static int failures = 0;

    public static void main(String[] args) {
        accepted("BAL|A", new Protocol.Balance("A"));
        accepted("TX|r1|A|B|30", new Protocol.Transfer("r1", "A", "B", 30));
        accepted("TX|r1|A|B|1000000000", new Protocol.Transfer("r1", "A", "B", 1_000_000_000L));

        refused("", "BAD_COMMAND");
        refused("HELLO|A", "BAD_COMMAND");
        refused("TX|r1|A|B", "BAD_FORMAT");
        refused("TX|r1|A|B|30|", "BAD_FORMAT");
        refused("TX||A|B|30", "BAD_ID");
        refused("TX|r1||B|30", "BAD_ACCOUNT");
        refused("TX|r1|A|A|30", "SAME_ACCOUNT");
        refused("TX|r1|A|B|0", "BAD_AMOUNT");
        refused("TX|r1|A|B|-10", "BAD_AMOUNT");
        refused("TX|r1|A|B|030", "BAD_AMOUNT");
        refused("TX|r1|A|B|1000000001", "BAD_AMOUNT");
        refused("TX|r1|A|B|99999999999999999999", "BAD_AMOUNT");
        refused("TX|r1|A|B|30\r", "BAD_AMOUNT");

        System.out.println(failures == 0 ? "TOUS LES TESTS PASSENT" : failures + " TEST(S) EN ECHEC");
        System.exit(failures == 0 ? 0 : 1);
    }

    private static void accepted(String line, Protocol.Request expected) {
        try {
            report(line, expected.toString(), Protocol.parse(line).toString());
        } catch (Protocol.ProtocolException e) {
            report(line, expected.toString(), Protocol.error(e.getMessage()));
        }
    }

    private static void refused(String line, String code) {
        try {
            report(line, Protocol.error(code), Protocol.parse(line).toString());
        } catch (Protocol.ProtocolException e) {
            report(line, Protocol.error(code), Protocol.error(e.getMessage()));
        }
    }

    private static void report(String line, String expected, String actual) {
        boolean ok = expected.equals(actual);
        if (!ok) {
            failures++;
        }
        System.out.println((ok ? "[OK]    " : "[ECHEC] ") + "\"" + line.replace("\r", "\\r") + "\" -> " + actual
                + (ok ? "" : " (attendu : " + expected + ")"));
    }
}
