package org.Cry_Legende.sHReminders;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.bukkit.configuration.ConfigurationSection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * La base MariaDB : les rappels en attente (une ligne par joueur et par rappel) et les groupes coupés par les joueurs.
 * <p>
 * Toutes les requêtes passent par un seul fil, dans l'ordre où elles sont demandées : une programmation et le
 * déclenchement qui la suit ne se croisent jamais. Le déclenchement est une instruction {@code UPDATE} ou {@code DELETE}
 * dont la condition reprend l'état lu : avec plusieurs serveurs sur la même base, un seul la voit réussir et c'est lui qui
 * déclenche.
 */
final class Base {

    @FunctionalInterface
    interface Requete<T> {
        T executer() throws SQLException;
    }

    private static final Pattern NOM_TABLE = Pattern.compile("[A-Za-z0-9_$]+(\\.[A-Za-z0-9_$]+)?");
    private static final String COLONNES = "uuid, reminder_id, player_name, main_trigger_time, main_triggered, "
            + "repeat_enabled, repeat_delay, max_repeat, repeat_count, next_repeat_time";
    private static final int LOT = 500;

    private final HikariDataSource pool;
    private final String tableRappels;
    private final String tableCoupes;
    private final ExecutorService fil = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "SHReminders-Base");
        t.setDaemon(true);
        return t;
    });

    private Base(HikariDataSource pool, String tableRappels, String tableCoupes) {
        this.pool = pool;
        this.tableRappels = tableRappels;
        this.tableCoupes = tableCoupes;
    }

    /** Prépare la connexion d'après la section {@code base-de-donnees}, sans l'ouvrir. Une section incomplète lève une erreur. */
    static Base ouvrir(ConfigurationSection s) {
        if (s == null) {
            throw new IllegalStateException("section base-de-donnees absente");
        }
        String url = s.getString("url", "").trim();
        String utilisateur = s.getString("utilisateur", "").trim();
        if (url.isEmpty() || utilisateur.isEmpty()) {
            throw new IllegalStateException("base-de-donnees.url et base-de-donnees.utilisateur sont à renseigner");
        }
        String rappels = table(s.getString("table-rappels", "shreminders_rappels"));
        String coupes = table(s.getString("table-coupes", "shreminders_muted"));
        int delai = Math.max(1000, s.getInt("delai-ms", 5000));

        HikariConfig hikari = new HikariConfig();
        hikari.setPoolName("SHReminders");
        hikari.setJdbcUrl(url);
        hikari.setUsername(utilisateur);
        hikari.setPassword(s.getString("mot-de-passe", ""));
        hikari.setDriverClassName("org.mariadb.jdbc.Driver");
        hikari.addDataSourceProperty("connectTimeout", String.valueOf(delai));
        hikari.addDataSourceProperty("socketTimeout", String.valueOf(Math.max(delai, 30_000)));
        // les décomptes de lignes ci-dessous sont les lignes trouvées, jamais les lignes modifiées
        hikari.addDataSourceProperty("useAffectedRows", "false");
        hikari.setMaximumPoolSize(2);
        hikari.setMinimumIdle(1);
        hikari.setConnectionTimeout(delai);
        // le serveur démarre même si la base est absente : le plugin réessaie jusqu'à ce qu'elle réponde
        hikari.setInitializationFailTimeout(-1);
        hikari.setKeepaliveTime(60_000);
        return new Base(new HikariDataSource(hikari), rappels, coupes);
    }

    private static String table(String nom) {
        String t = nom == null ? "" : nom.trim();
        if (!NOM_TABLE.matcher(t).matches()) {
            throw new IllegalStateException("nom de table invalide : " + nom);
        }
        return t;
    }

    /** Lance la requête sur le fil de la base ; une erreur SQL termine le futur en erreur. */
    <T> CompletableFuture<T> async(Requete<T> requete) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return requete.executer();
            } catch (SQLException e) {
                throw new CompletionException(e);
            }
        }, fil);
    }

    /** Termine les requêtes déjà demandées (au plus {@code secondes}), puis ferme la connexion. */
    void fermer(int secondes) {
        fil.shutdown();
        try {
            if (!fil.awaitTermination(secondes, TimeUnit.SECONDS)) {
                fil.shutdownNow();
            }
        } catch (InterruptedException e) {
            fil.shutdownNow();
            Thread.currentThread().interrupt();
        }
        pool.close();
    }

    String tableRappels() {
        return tableRappels;
    }

    // ------------------------------------------------------------------ tables

    /** Crée les tables qui manquent. Une table déjà là ne demande aucun droit CREATE. */
    void preparer() throws SQLException {
        try (Connection c = pool.getConnection(); Statement st = c.createStatement()) {
            if (!existe(c, tableRappels)) {
                st.executeUpdate("CREATE TABLE IF NOT EXISTS " + tableRappels + " ("
                        + "uuid CHAR(36) NOT NULL, "
                        + "reminder_id VARCHAR(190) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL, "
                        + "player_name VARCHAR(64) NULL, "
                        + "main_trigger_time BIGINT NOT NULL, "
                        + "main_triggered TINYINT(1) NOT NULL DEFAULT 0, "
                        + "repeat_enabled TINYINT(1) NOT NULL DEFAULT 0, "
                        + "repeat_delay BIGINT NOT NULL DEFAULT 0, "
                        + "max_repeat INT NOT NULL DEFAULT 0, "
                        + "repeat_count INT NOT NULL DEFAULT 0, "
                        + "next_repeat_time BIGINT NOT NULL DEFAULT 0, "
                        + "PRIMARY KEY (uuid, reminder_id)"
                        + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci");
            }
            if (!existe(c, tableCoupes)) {
                st.executeUpdate("CREATE TABLE IF NOT EXISTS " + tableCoupes + " ("
                        + "uuid CHAR(36) NOT NULL, "
                        + "reminder_group VARCHAR(32) NOT NULL, "
                        + "player_name VARCHAR(16) NOT NULL, "
                        + "muted_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, "
                        + "PRIMARY KEY (uuid, reminder_group)"
                        + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci");
            }
        }
    }

    // Métadonnées plutôt qu'un SELECT qui échoue : le pilote écrirait l'erreur dans la console
    private static boolean existe(Connection c, String table) throws SQLException {
        int point = table.indexOf('.');
        String catalogue = point < 0 ? c.getCatalog() : table.substring(0, point);
        try (ResultSet rs = c.getMetaData().getTables(catalogue, null, table.substring(point + 1), new String[]{"TABLE"})) {
            return rs.next();
        }
    }

    // ------------------------------------------------------------------ rappels

    List<Rappel> charger() throws SQLException {
        List<Rappel> rappels = new ArrayList<>();
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT " + COLONNES + " FROM " + tableRappels);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                rappels.add(lire(rs));
            }
        }
        return rappels;
    }

    /** Le rappel en base, ou null. */
    Rappel trouver(UUID joueur, String id) throws SQLException {
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT " + COLONNES + " FROM " + tableRappels + " WHERE uuid = ? AND reminder_id = ?")) {
            ps.setString(1, joueur.toString());
            ps.setString(2, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? lire(rs) : null;
            }
        }
    }

    private static Rappel lire(ResultSet rs) throws SQLException {
        return new Rappel(UUID.fromString(rs.getString(1)), rs.getString(3), rs.getString(2), rs.getLong(4), rs.getInt(5) != 0,
                rs.getInt(6) != 0, rs.getLong(7), rs.getInt(8), rs.getInt(9), rs.getLong(10));
    }

    /** Programme un rappel ; celui du même identifiant déjà programmé pour ce joueur est remplacé. */
    void ecrire(Rappel r) throws SQLException {
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("INSERT INTO " + tableRappels + " (" + COLONNES + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                     + "ON DUPLICATE KEY UPDATE player_name = VALUES(player_name), main_trigger_time = VALUES(main_trigger_time), "
                     + "main_triggered = VALUES(main_triggered), repeat_enabled = VALUES(repeat_enabled), repeat_delay = VALUES(repeat_delay), "
                     + "max_repeat = VALUES(max_repeat), repeat_count = VALUES(repeat_count), next_repeat_time = VALUES(next_repeat_time)")) {
            lier(ps, r);
            ps.executeUpdate();
        }
    }

    private static void lier(PreparedStatement ps, Rappel r) throws SQLException {
        ps.setString(1, r.joueur().toString());
        ps.setString(2, r.id());
        ps.setString(3, r.pseudo());
        ps.setLong(4, r.echeance());
        ps.setInt(5, r.declenche() ? 1 : 0);
        ps.setInt(6, r.repete() ? 1 : 0);
        ps.setLong(7, r.intervalleMs());
        ps.setInt(8, r.repetitionsMax());
        ps.setInt(9, r.repetitions());
        ps.setLong(10, r.prochaineRepetition());
    }

    /** Supprime tous les rappels d'un identifiant ; rend le nombre de lignes supprimées. */
    int supprimerId(String id) throws SQLException {
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("DELETE FROM " + tableRappels + " WHERE reminder_id = ?")) {
            ps.setString(1, id);
            return ps.executeUpdate();
        }
    }

    /**
     * Réclame le rappel principal tel qu'il a été lu (pas encore passé, à cette heure). Vrai pour un seul serveur.
     * Avec répétition, la ligne passe à « passé » et la première répétition est fixée à {@code prochaine} ; sans
     * répétition, la ligne est supprimée.
     */
    boolean reclamerPrincipal(Rappel vu, long prochaine) throws SQLException {
        try (Connection c = pool.getConnection()) {
            if (vu.repete()) {
                try (PreparedStatement ps = c.prepareStatement("UPDATE " + tableRappels + " SET main_triggered = 1, next_repeat_time = ? "
                        + "WHERE uuid = ? AND reminder_id = ? AND main_triggered = 0 AND main_trigger_time = ?")) {
                    ps.setLong(1, prochaine);
                    ps.setString(2, vu.joueur().toString());
                    ps.setString(3, vu.id());
                    ps.setLong(4, vu.echeance());
                    return ps.executeUpdate() == 1;
                }
            }
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM " + tableRappels
                    + " WHERE uuid = ? AND reminder_id = ? AND main_triggered = 0 AND main_trigger_time = ?")) {
                ps.setString(1, vu.joueur().toString());
                ps.setString(2, vu.id());
                ps.setLong(3, vu.echeance());
                return ps.executeUpdate() == 1;
            }
        }
    }

    /** Comme le rappel principal, mais la ligne reste, « passée » et sans répétition : le joueur était absent. */
    boolean garder(Rappel vu) throws SQLException {
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("UPDATE " + tableRappels + " SET main_triggered = 1 "
                     + "WHERE uuid = ? AND reminder_id = ? AND main_triggered = 0 AND main_trigger_time = ?")) {
            ps.setString(1, vu.joueur().toString());
            ps.setString(2, vu.id());
            ps.setLong(3, vu.echeance());
            return ps.executeUpdate() == 1;
        }
    }

    /** Supprime un rappel gardé pour une absence ; reprogrammé entre-temps, il n'est plus « passé » et reste. */
    void oublierManque(Rappel vu) throws SQLException {
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("DELETE FROM " + tableRappels
                     + " WHERE uuid = ? AND reminder_id = ? AND main_triggered = 1 AND repeat_enabled = 0 AND main_trigger_time = ?")) {
            ps.setString(1, vu.joueur().toString());
            ps.setString(2, vu.id());
            ps.setLong(3, vu.echeance());
            ps.executeUpdate();
        }
    }

    /**
     * Réclame la répétition telle qu'elle a été lue (même numéro, même heure). Vrai pour un seul serveur. La dernière
     * supprime la ligne ; sinon le compteur monte et la suivante est fixée à {@code prochaine}.
     */
    boolean reclamerRepetition(Rappel vu, boolean derniere, long prochaine) throws SQLException {
        try (Connection c = pool.getConnection()) {
            if (derniere) {
                try (PreparedStatement ps = c.prepareStatement("DELETE FROM " + tableRappels
                        + " WHERE uuid = ? AND reminder_id = ? AND main_triggered = 1 AND repeat_count = ? AND next_repeat_time = ?")) {
                    ps.setString(1, vu.joueur().toString());
                    ps.setString(2, vu.id());
                    ps.setInt(3, vu.repetitions());
                    ps.setLong(4, vu.prochaineRepetition());
                    return ps.executeUpdate() == 1;
                }
            }
            try (PreparedStatement ps = c.prepareStatement("UPDATE " + tableRappels + " SET repeat_count = ?, next_repeat_time = ? "
                    + "WHERE uuid = ? AND reminder_id = ? AND main_triggered = 1 AND repeat_count = ? AND next_repeat_time = ?")) {
                ps.setInt(1, vu.repetitions() + 1);
                ps.setLong(2, prochaine);
                ps.setString(3, vu.joueur().toString());
                ps.setString(4, vu.id());
                ps.setInt(5, vu.repetitions());
                ps.setLong(6, vu.prochaineRepetition());
                return ps.executeUpdate() == 1;
            }
        }
    }

    /**
     * Ajoute des rappels sans toucher à ceux qui sont déjà en base (même joueur, même identifiant).
     *
     * @return le nombre de lignes de la table avant et après
     */
    long[] ajouterSansRemplacer(List<Rappel> rappels) throws SQLException {
        try (Connection c = pool.getConnection()) {
            long avant = compter(c);
            c.setAutoCommit(false);
            try (PreparedStatement ps = c.prepareStatement("INSERT IGNORE INTO " + tableRappels + " (" + COLONNES + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                int enCours = 0;
                for (Rappel r : rappels) {
                    lier(ps, r);
                    ps.addBatch();
                    if (++enCours >= LOT) {
                        ps.executeBatch();
                        c.commit();
                        enCours = 0;
                    }
                }
                ps.executeBatch();
                c.commit();
            } catch (SQLException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
            return new long[]{avant, compter(c)};
        }
    }

    private long compter(Connection c) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + tableRappels)) {
            return rs.next() ? rs.getLong(1) : 0L;
        }
    }

    /** Clés « uuid:identifiant » de toutes les lignes. */
    Set<String> cles() throws SQLException {
        Set<String> cles = new HashSet<>();
        try (Connection c = pool.getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT uuid, reminder_id FROM " + tableRappels)) {
            while (rs.next()) {
                cles.add(rs.getString(1).toLowerCase(Locale.ROOT) + ":" + rs.getString(2));
            }
        }
        return cles;
    }

    // ------------------------------------------------------------------ groupes coupés

    /** « uuid:groupe » de tous les groupes coupés. */
    Set<String> coupes() throws SQLException {
        Set<String> coupes = new HashSet<>();
        try (Connection c = pool.getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT uuid, reminder_group FROM " + tableCoupes)) {
            while (rs.next()) {
                coupes.add(rs.getString(1).toLowerCase(Locale.ROOT) + ":" + Definitions.normaliser(rs.getString(2)));
            }
        }
        return coupes;
    }

    void couper(UUID joueur, String pseudo, String groupe, boolean coupe) throws SQLException {
        try (Connection c = pool.getConnection()) {
            if (coupe) {
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + tableCoupes
                        + " (uuid, reminder_group, player_name) VALUES (?, ?, ?) ON DUPLICATE KEY UPDATE player_name = VALUES(player_name)")) {
                    ps.setString(1, joueur.toString());
                    ps.setString(2, groupe);
                    ps.setString(3, pseudo);
                    ps.executeUpdate();
                }
            } else {
                try (PreparedStatement ps = c.prepareStatement("DELETE FROM " + tableCoupes + " WHERE uuid = ? AND reminder_group = ?")) {
                    ps.setString(1, joueur.toString());
                    ps.setString(2, groupe);
                    ps.executeUpdate();
                }
            }
        }
    }
}
