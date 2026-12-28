import java.util.Collection;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** Transforme une ligne de texte en requête valide, ou la refuse avec un code d'erreur. */
public final class Protocol {
    public static final int MAX_LINE_BYTES = 512;
    public static final long MAX_AMOUNT = 1_000_000_000L;

    private static final String ID_FORMAT = "[A-Za-z0-9_-]{1,64}";
    private static final String ACCOUNT_FORMAT = "[A-Za-z0-9]{1,32}";
    private static final String AMOUNT_FORMAT = "[1-9][0-9]{0,9}";

    public sealed interface Request permits Balance, Transfer {}

    public record Balance(String account) implements Request {}

    public record Transfer(String id, String source, String destination, long amount) implements Request {}

    public static final class ProtocolException extends Exception {
        private static final long serialVersionUID = 1L;

        public ProtocolException(String code) {
            super(code);
        }
    }

    private Protocol() {}

    public static Request parse(String line) throws ProtocolException {
        String[] fields = line.split("\\|", -1);
        switch (fields[0]) {
            case "BAL":
                requireFieldCount(fields, 2);
                return new Balance(account(fields[1]));
            case "TX":
                requireFieldCount(fields, 5);
                return transfer(fields);
            default:
                throw new ProtocolException("BAD_COMMAND");
        }
    }

    public static String error(String code) {
        return "ERR|" + code;
    }

    /** Forme écrite d'un virement : la même sur le réseau et dans le journal. */
    public static String format(Transfer t) {
        return String.join("|", "TX", t.id(), t.source(), t.destination(), String.valueOf(t.amount()));
    }

    public static String formatBalances(Map<String, Long> balances) {
        return new TreeMap<>(balances).entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue())
                .collect(Collectors.joining("|"));
    }

    /** Lit des éléments comme "A=100". */
    public static Map<String, Long> parseBalances(Collection<String> items) {
        Map<String, Long> balances = new TreeMap<>();
        for (String item : items) {
            String[] parts = item.split("=", -1);
            if (parts.length != 2 || !parts[0].matches(ACCOUNT_FORMAT) || !parts[1].matches("[0-9]{1,15}")) {
                throw new IllegalArgumentException("compte invalide : " + item + " (exemple : A=100)");
            }
            if (balances.put(parts[0], Long.parseLong(parts[1])) != null) {
                throw new IllegalArgumentException("compte en double : " + parts[0]);
            }
        }
        return balances;
    }

    private static Transfer transfer(String[] fields) throws ProtocolException {
        if (!fields[1].matches(ID_FORMAT)) {
            throw new ProtocolException("BAD_ID");
        }
        String source = account(fields[2]);
        String destination = account(fields[3]);
        if (source.equals(destination)) {
            throw new ProtocolException("SAME_ACCOUNT");
        }
        return new Transfer(fields[1], source, destination, amount(fields[4]));
    }

    private static String account(String text) throws ProtocolException {
        if (!text.matches(ACCOUNT_FORMAT)) {
            throw new ProtocolException("BAD_ACCOUNT");
        }
        return text;
    }

    private static long amount(String text) throws ProtocolException {
        if (!text.matches(AMOUNT_FORMAT)) {
            throw new ProtocolException("BAD_AMOUNT");
        }
        long value = Long.parseLong(text);
        if (value > MAX_AMOUNT) {
            throw new ProtocolException("BAD_AMOUNT");
        }
        return value;
    }

    private static void requireFieldCount(String[] fields, int expected) throws ProtocolException {
        if (fields.length != expected) {
            throw new ProtocolException("BAD_FORMAT");
        }
    }
}
