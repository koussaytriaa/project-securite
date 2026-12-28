import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Contrôleur indépendant : compare le journal du serveur et l'historique du client.
 * Il n'utilise ni Ledger, ni Journal, ni Protocol : une erreur dans ces classes ne peut pas se cacher ici.
 */
public final class Checker {
    private static final String UNIQUE = "Un seul enregistrement par ID";
    private static final String MATCHED = "Chaque effet correspond a une demande envoyee";
    private static final String BALANCES = "Soldes corrects a chaque ligne";
    private static final String TOTAL = "Total inchange";
    private static final String REPLIES = "Reponses conformes au journal";

    private record Effect(String request, String result) {}

    private final Map<String, List<String>> errors = new LinkedHashMap<>();
    private final Map<String, Long> balances = new TreeMap<>();
    private final Map<String, Set<Long>> balancesSeen = new TreeMap<>();
    private final Map<String, Effect> effects = new LinkedHashMap<>();
    private final Map<Integer, String> requests = new TreeMap<>();
    private final Map<Integer, String> outcomes = new TreeMap<>();
    private long initialTotal;

    private Checker() {
        for (String property : List.of(UNIQUE, MATCHED, BALANCES, TOTAL, REPLIES)) {
            errors.put(property, new ArrayList<>());
        }
    }

    public static void main(String[] args) {
        Path journal = Path.of(args.length > 0 ? args[0] : "data/journal.log");
        Path history = Path.of(args.length > 1 ? args[1] : "data/history.log");
        try {
            System.exit(check(journal, history) == 0 ? 0 : 1);
        } catch (IOException | RuntimeException e) {
            System.out.println("CONTROLE IMPOSSIBLE : " + e);
            System.exit(1);
        }
    }

    /** Affiche le rapport et retourne le nombre d'erreurs. */
    public static int check(Path journal, Path history) throws IOException {
        Checker checker = new Checker();
        checker.readJournal(completeLines(journal));
        checker.readHistory(completeLines(history));
        checker.compareEffects();
        checker.compareReplies();
        return checker.report();
    }

    private void readJournal(List<String> lines) {
        if (lines.isEmpty() || !lines.get(0).startsWith("INIT|")) {
            throw new IllegalArgumentException("le journal ne commence pas par INIT");
        }
        for (String item : lines.get(0).substring(5).split("\\|")) {
            String[] parts = item.split("=");
            setBalance(parts[0], Long.parseLong(parts[1]));
        }
        initialTotal = total();
        for (String line : lines.subList(1, lines.size())) {
            String[] parts = line.split(" => ");
            String[] fields = parts[0].split("\\|");
            if (parts.length != 2 || fields.length != 5 || !fields[0].equals("TX")) {
                throw new IllegalArgumentException("ligne de journal illisible : " + line);
            }
            if (effects.putIfAbsent(fields[1], new Effect(parts[0], parts[1])) != null) {
                fail(UNIQUE, "ID " + fields[1] + " enregistre plusieurs fois");
            }
            checkMovement(fields, parts[1]);
        }
    }

    /** Part des soldes écrits par le serveur et vérifie l'écart avec les soldes précédents. */
    private void checkMovement(String[] fields, String result) {
        String id = fields[1];
        String source = fields[2];
        String destination = fields[3];
        long amount = Long.parseLong(fields[4]);
        if (amount <= 0 || !balances.containsKey(source) || !balances.containsKey(destination)) {
            fail(BALANCES, id + " : montant ou compte interdit");
            return;
        }
        long sourceBefore = balances.get(source);
        long destinationBefore = balances.get(destination);
        if (result.equals("ERR|FUNDS")) {
            if (sourceBefore >= amount) {
                fail(BALANCES, id + " refuse alors que " + source + " avait " + sourceBefore);
            }
            return;
        }
        String[] parts = result.split("\\|");
        if (parts.length != 5 || !result.startsWith("OK|TX|" + id + "|")
                || !parts[3].startsWith(source + "=") || !parts[4].startsWith(destination + "=")) {
            fail(BALANCES, id + " : resultat illisible " + result);
            return;
        }
        long sourceAfter = Long.parseLong(parts[3].substring(source.length() + 1));
        long destinationAfter = Long.parseLong(parts[4].substring(destination.length() + 1));
        if (sourceBefore - sourceAfter != amount || destinationAfter - destinationBefore != amount) {
            fail(BALANCES, id + " : attendu un mouvement de " + amount + ", lu " + source + " " + sourceBefore
                    + "->" + sourceAfter + " et " + destination + " " + destinationBefore + "->" + destinationAfter);
        }
        if (sourceAfter < 0) {
            fail(BALANCES, id + " : solde negatif pour " + source);
        }
        setBalance(source, sourceAfter);
        setBalance(destination, destinationAfter);
        if (total() != initialTotal) {
            fail(TOTAL, "apres " + id + " : " + total() + " au lieu de " + initialTotal);
        }
    }

    private void readHistory(List<String> lines) {
        for (String line : lines) {
            String[] parts = line.split("\\|", 3);
            int number = Integer.parseInt(parts[1]);
            if (parts[0].equals("ENVOI")) {
                requests.put(number, parts[2]);
                outcomes.put(number, "SANS_REPONSE");
            } else {
                outcomes.put(number, parts[0].equals("REPONSE") ? parts[2] : parts[0]);
            }
        }
    }

    private void compareEffects() {
        for (Effect effect : effects.values()) {
            boolean sent = requests.entrySet().stream().anyMatch(entry -> entry.getValue().equals(effect.request())
                    && !outcomes.get(entry.getKey()).equals("NON_ENVOYE"));
            if (!sent) {
                fail(MATCHED, "aucun envoi pour " + effect.request());
            }
        }
    }

    private void compareReplies() {
        requests.forEach((number, request) -> {
            String problem = replyProblem(request, outcomes.get(number));
            if (problem != null) {
                fail(REPLIES, "envoi " + number + " (" + request + ") : " + problem);
            }
        });
    }

    /** Retourne null si la réponse reçue est compatible avec le journal. */
    private String replyProblem(String request, String reply) {
        String[] fields = request.split("\\|");
        Effect effect = fields.length > 1 && fields[0].equals("TX") ? effects.get(fields[1]) : null;
        if (reply.startsWith("OK|TX|") || reply.equals("ERR|FUNDS")) {
            if (effect == null || !effect.request().equals(request)) {
                return "reponse " + reply + " absente du journal";
            }
            return effect.result().equals(reply) ? null : "recu " + reply + ", journal " + effect.result();
        }
        if (reply.equals("ERR|ID_COLLISION")) {
            boolean collision = effect != null && !effect.request().equals(request);
            return collision ? null : "collision annoncee sans autre demande enregistree";
        }
        if (reply.equals("ERR|UNKNOWN_ACCOUNT") && fields.length == 5) {
            boolean unknown = !balances.containsKey(fields[2]) || !balances.containsKey(fields[3]);
            return unknown ? null : "compte annonce inconnu alors qu'il existe";
        }
        if (reply.startsWith("OK|BAL|")) {
            String[] parts = reply.split("\\|");
            boolean known = balancesSeen.getOrDefault(parts[2], Set.of()).contains(Long.parseLong(parts[3]));
            return known ? null : "solde " + parts[3] + " jamais atteint par " + parts[2];
        }
        return null;
    }

    private int report() {
        System.out.println("=== CONTROLEUR INDEPENDANT ===");
        requests.forEach((number, request) -> {
            if (request.startsWith("TX|")) {
                System.out.println("envoi " + number + " : " + request + " | client : " + outcomes.get(number)
                        + " | journal : " + journalState(request));
            }
        });
        int count = 0;
        for (Map.Entry<String, List<String>> property : errors.entrySet()) {
            boolean ok = property.getValue().isEmpty();
            System.out.println((ok ? "[OK]     " : "[ERREUR] ") + property.getKey());
            property.getValue().forEach(detail -> System.out.println("         - " + detail));
            count += property.getValue().size();
        }
        System.out.println("Soldes finaux : " + balances + ", total " + total() + " (initial " + initialTotal + ")");
        System.out.println(count == 0 ? "VERDICT : CONFORME" : "VERDICT : " + count + " ERREUR(S)");
        return count;
    }

    private String journalState(String request) {
        String[] fields = request.split("\\|");
        Effect effect = fields.length > 1 ? effects.get(fields[1]) : null;
        if (effect == null) {
            return "ABSENT";
        }
        if (!effect.request().equals(request)) {
            return "ID deja utilise par " + effect.request();
        }
        return "ENREGISTRE " + effect.result();
    }

    private void setBalance(String account, long value) {
        balances.put(account, value);
        balancesSeen.computeIfAbsent(account, key -> new HashSet<>()).add(value);
    }

    private long total() {
        return balances.values().stream().mapToLong(Long::longValue).sum();
    }

    private void fail(String property, String detail) {
        errors.get(property).add(detail);
    }

    /** Une dernière ligne sans LF n'a jamais été confirmée : elle est ignorée. */
    private static List<String> completeLines(Path path) throws IOException {
        String content = Files.readString(path, StandardCharsets.UTF_8);
        return content.substring(0, content.lastIndexOf('\n') + 1).lines().toList();
    }
}
