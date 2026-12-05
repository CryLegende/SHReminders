package org.Cry_Legende.sHReminders;

import com.google.gson.JsonObject;
import org.Cry_Legende.sHReminders.Definitions.Definition;
import org.Cry_Legende.sHReminders.network.NetBus;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.nio.file.Files;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/**
 * Le planificateur des rappels.
 * <p>
 * Chaque seconde, sur le fil principal, il prend dans la file les rappels dus et les réclame en base : le rappel
 * principal part même si le joueur est hors ligne (sa commande console est lancée), une répétition ne part que si le
 * joueur est sur ce serveur ; sinon elle attend sa connexion. La base décide : si plusieurs serveurs partagent les
 * rappels (SHNetwork), un seul déclenche chacun d'eux.
 */
final class Moteur implements Listener {

    private static final long REESSAI_MS = 10_000L;
    private static final int ATTENTE_CHARGEMENT_S = 15;

    private final SHReminders plugin;
    private final Base base;
    private final Rappels rappels = new Rappels();
    private final Reseau reseau;
    /** Terminé quand les rappels sont chargés ; une programmation lancée avant attend. */
    private final CompletableFuture<Void> pret = new CompletableFuture<>();
    private final Set<String> orphelinsSignales = ConcurrentHashMap.newKeySet();
    private volatile boolean ferme;
    private volatile long dernierAvertissement;
    private BukkitTask horloge;

    Moteur(SHReminders plugin, Base base, Reseau reseau) {
        this.plugin = plugin;
        this.base = base;
        this.reseau = reseau;
    }

    Rappels rappels() {
        return rappels;
    }

    boolean enReseau() {
        return reseau != null;
    }

    boolean charge() {
        return pret.isDone() && !pret.isCompletedExceptionally();
    }

    // ------------------------------------------------------------------ démarrage et arrêt

    /** Prépare la base, reprend reminders.yml s'il existe, charge les rappels et lance le planificateur. */
    void demarrer() {
        if (reseau != null) {
            reseau.ecouter(this::message);
        }
        Thread chargeur = new Thread(this::chargerAuDemarrage, "SHReminders-Demarrage");
        chargeur.setDaemon(true);
        chargeur.start();
        horloge = Bukkit.getScheduler().runTaskTimer(plugin, this::tic, 20L, 20L);
    }

    void arreter() {
        ferme = true;
        if (horloge != null) {
            horloge.cancel();
        }
    }

    private void chargerAuDemarrage() {
        while (!ferme) {
            try {
                base.async(() -> {
                    base.preparer();
                    return null;
                }).join();
                reprendreAncienFichier(null);
                List<Rappel> charges = base.async(base::charger).join();
                CompletableFuture<Void> applique = new CompletableFuture<>();
                surFilPrincipal(() -> {
                    rappels.remplacerTout(charges);
                    retirerOrphelins();
                    plugin.getLogger().info(charges.size() + " rappels en attente chargés (" + base.tableRappels() + ").");
                    applique.complete(null);
                });
                applique.get(60, TimeUnit.SECONDS);
                pret.complete(null);
                return;
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                if (ferme) {
                    return;
                }
                Throwable cause = e.getCause() != null ? e.getCause() : e;
                plugin.getLogger().warning("Base des rappels injoignable, nouvel essai dans " + REESSAI_MS / 1000 + " s : " + cause.getMessage());
                try {
                    Thread.sleep(REESSAI_MS);
                } catch (InterruptedException interrompu) {
                    return;
                }
            }
        }
    }

    /**
     * Reprend reminders.yml dans la base : chaque rappel du fichier qui n'y est pas encore est ajouté, ceux qui y sont
     * déjà ne sont pas touchés. Le fichier est supprimé une fois chaque rappel retrouvé en base. Bloque : hors du fil
     * principal seulement.
     *
     * @return {ajoutés, déjà en base}, ou null s'il n'y a pas de fichier
     */
    long[] reprendreAncienFichier(CommandSender demandeur) {
        File fichier = new File(plugin.getDataFolder(), AncienFichier.NOM);
        if (!fichier.isFile()) {
            return null;
        }
        AncienFichier.Lecture lecture;
        try {
            lecture = AncienFichier.lire(fichier);
        } catch (Exception e) {
            plugin.getLogger().log(Level.SEVERE, AncienFichier.NOM + " illisible : fichier gardé, rien de repris.", e);
            return null;
        }
        long[] compte = base.async(() -> base.ajouterSansRemplacer(lecture.rappels())).join();
        Set<String> enBase = base.async(base::cles).join();
        int manquants = 0;
        for (Rappel r : lecture.rappels()) {
            if (!enBase.contains(r.joueur().toString().toLowerCase(Locale.ROOT) + ":" + r.id())) {
                manquants++;
            }
        }
        long ajoutes = compte[1] - compte[0];
        long deja = lecture.rappels().size() - ajoutes;
        if (manquants > 0 || lecture.illisibles() > 0) {
            plugin.getLogger().severe(AncienFichier.NOM + " : " + lecture.rappels().size() + " rappels lus, " + ajoutes + " ajoutés, "
                    + manquants + " introuvables en base, " + lecture.illisibles() + " entrées illisibles : fichier gardé.");
        } else {
            try {
                Files.delete(fichier.toPath());
                plugin.getLogger().info(AncienFichier.NOM + " repris dans la base : " + lecture.rappels().size() + " rappels ("
                        + ajoutes + " ajoutés, " + deja + " déjà en base), fichier supprimé.");
            } catch (Exception e) {
                plugin.getLogger().warning(AncienFichier.NOM + " repris dans la base mais pas supprimé : " + e.getMessage());
            }
        }
        return new long[]{ajoutes, deja};
    }

    /** Rappels dont l'identifiant n'est plus dans config.yml : supprimés seul, ignorés en réseau (un autre serveur peut les connaître). */
    int retirerOrphelins() {
        Definitions defs = plugin.definitions();
        Set<String> ids = new HashSet<>();
        int n = 0;
        for (Rappel r : rappels.tous()) {
            if (!defs.contient(r.id())) {
                n++;
                ids.add(r.id());
                if (reseau == null) {
                    rappels.retirer(r);
                }
            }
        }
        if (reseau == null) {
            for (String id : ids) {
                plugin.getLogger().warning("Le rappel « " + id + " » n'a plus de configuration : ses rappels en attente sont supprimés.");
                base.async(() -> base.supprimerId(id)).exceptionally(e -> {
                    erreur("Suppression des rappels « " + id + " » impossible", e);
                    return null;
                });
            }
        }
        return n;
    }

    // ------------------------------------------------------------------ planificateur

    /** Chaque seconde, sur le fil principal : seuls les rappels dus sont regardés. */
    private void tic() {
        if (ferme || !charge()) {
            return;
        }
        long maintenant = System.currentTimeMillis();
        Definitions defs = plugin.definitions();
        for (Rappel r : rappels.echus(maintenant)) {
            Definition def = defs.get(r.id());
            if (def == null) {
                if (orphelinsSignales.add(r.id())) {
                    plugin.getLogger().warning("Le rappel « " + r.id() + " » n'a pas de configuration sur ce serveur : ignoré ici.");
                }
                continue;
            }
            if (!r.declenche()) {
                reclamerPrincipal(r, def, maintenant);
            } else if (r.repete()) {
                if (Bukkit.getPlayer(r.joueur()) == null) {
                    rappels.garer(r);
                } else {
                    reclamerRepetition(r, def, maintenant);
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void connexion(PlayerJoinEvent event) {
        UUID joueur = event.getPlayer().getUniqueId();
        // ses répétitions en attente partent au tic suivant
        surFilPrincipal(() -> rappels.reveiller(joueur, System.currentTimeMillis()));
    }

    private void reclamerPrincipal(Rappel r, Definition def, long maintenant) {
        long prochaine = r.repete() ? maintenant + r.intervalleMs() : 0L;
        // à l'arrêt, une réclamation pas encore partie attend le prochain démarrage plutôt que d'être perdue
        base.async(() -> ferme ? null : base.reclamerPrincipal(r, prochaine)).whenComplete((gagne, erreur) -> surFilPrincipal(() -> {
            if (gagne == null && erreur == null) {
                return;
            }
            if (erreur != null) {
                erreur("Déclenchement d'un rappel impossible", erreur);
                rappels.reporter(r, System.currentTimeMillis() + REESSAI_MS);
            } else if (gagne) {
                principalGagne(r, def, prochaine);
            } else {
                // déclenché par un autre serveur, ou reprogrammé entre-temps : on relit
                relire(r);
            }
        }));
    }

    private void principalGagne(Rappel r, Definition def, long prochaine) {
        Player joueur = Bukkit.getPlayer(r.joueur());
        String pseudo = pseudo(r, joueur);
        if (!def.commande().isEmpty() && pseudo != null) {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), Textes.couleurs(def.commande()).replace("%player%", pseudo));
        }
        if (joueur != null) {
            montrer(joueur, def, false);
        }
        rappels.remplacer(r, r.repete() ? r.principalPasse(prochaine) : null);
        if (reseau != null) {
            reseau.fire(r.joueur(), r.id());
        }
    }

    private void reclamerRepetition(Rappel r, Definition def, long maintenant) {
        boolean derniere = Rappel.derniere(r.repetitions(), r.repetitionsMax());
        long prochaine = maintenant + r.intervalleMs();
        base.async(() -> ferme ? null : base.reclamerRepetition(r, derniere, prochaine)).whenComplete((gagne, erreur) -> surFilPrincipal(() -> {
            if (gagne == null && erreur == null) {
                return;
            }
            if (erreur != null) {
                erreur("Répétition d'un rappel impossible", erreur);
                rappels.reporter(r, System.currentTimeMillis() + REESSAI_MS);
            } else if (gagne) {
                Player joueur = Bukkit.getPlayer(r.joueur());
                if (joueur != null) {
                    if (!def.commandeRepetition().isEmpty()) {
                        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), Textes.couleurs(def.commandeRepetition()).replace("%player%", joueur.getName()));
                    }
                    montrer(joueur, def, true);
                }
                rappels.remplacer(r, derniere ? null : r.repetitionFaite(prochaine));
                if (reseau != null) {
                    reseau.changed(r.joueur(), r.id());
                }
            } else {
                relire(r);
            }
        }));
    }

    /** Pseudo pour la commande : en ligne ici, sinon celui de la programmation, sinon en ligne ailleurs, sinon le dernier connu. */
    private String pseudo(Rappel r, Player joueur) {
        if (joueur != null) {
            return joueur.getName();
        }
        if (r.pseudo() != null) {
            return r.pseudo();
        }
        if (reseau != null) {
            String ailleurs = reseau.pseudoEnLigne(r.joueur()).orElse(null);
            if (ailleurs != null) {
                return ailleurs;
            }
        }
        String connu = Bukkit.getOfflinePlayer(r.joueur()).getName();
        if (connu == null) {
            plugin.getLogger().warning("Pseudo introuvable pour " + r.joueur() + " (rappel « " + r.id() + " ») : commande non lancée.");
        }
        return connu;
    }

    /** Titre, message, barre d'action et son, sauf si le joueur a coupé le groupe du rappel. */
    private void montrer(Player joueur, Definition def, boolean repetition) {
        Coupures coupures = plugin.coupures();
        if (coupures != null && coupures.coupe(joueur.getUniqueId(), def.groupe())) {
            return;
        }
        Affichage.montrer(joueur, repetition ? def.afficheRepetition() : def.affiche(), plugin.tempsTitre());
    }

    /** Relit un rappel en base et remplace la copie en mémoire, si elle n'a pas changé entre-temps. */
    private void relire(Rappel vu) {
        relire(vu.joueur(), vu.id(), vu);
    }

    private void relire(UUID joueur, String id, Rappel vu) {
        if (ferme) {
            return;
        }
        base.async(() -> base.trouver(joueur, id)).whenComplete((frais, erreur) -> surFilPrincipal(() -> {
            if (erreur != null) {
                erreur("Lecture d'un rappel impossible", erreur);
                if (vu != null) {
                    rappels.reporter(vu, System.currentTimeMillis() + REESSAI_MS);
                }
                return;
            }
            Rappel actuel = rappels.de(joueur, id);
            if (vu != null && actuel != vu) {
                return;
            }
            if (frais == null) {
                if (actuel != null) {
                    rappels.retirer(actuel);
                }
            } else {
                rappels.mettre(frais);
            }
        }));
    }

    /** Prévient les autres serveurs que tous les rappels ont changé. */
    void annoncerRelecture() {
        if (reseau != null) {
            reseau.reload();
        }
    }

    /** Relit tous les rappels de la base. */
    CompletableFuture<Void> toutRelire() {
        return base.async(base::charger).thenAccept(charges -> surFilPrincipal(() -> {
            rappels.remplacerTout(charges);
            if (reseau == null) {
                retirerOrphelins();
            }
        }));
    }

    // ------------------------------------------------------------------ réseau

    private void message(JsonObject m) {
        try {
            switch (m.get("type").getAsString()) {
                case "changed" -> relire(UUID.fromString(m.get("uuid").getAsString()), m.get("id").getAsString(), null);
                case "reload" -> toutRelire();
                case "fire" -> {
                    UUID joueur = UUID.fromString(m.get("uuid").getAsString());
                    String id = m.get("id").getAsString();
                    relire(joueur, id, null);
                    // déclenché par un autre serveur : montré ici si le joueur y est
                    Player p = Bukkit.getPlayer(joueur);
                    Definition def = plugin.definitions().get(id);
                    if (p != null && def != null) {
                        montrer(p, def, false);
                    }
                }
                default -> {
                }
            }
        } catch (RuntimeException e) {
            plugin.getLogger().fine("Message du réseau ignoré : " + e);
        }
    }

    // ------------------------------------------------------------------ programmation

    /**
     * Programme le rappel {@code id} pour un joueur, même hors ligne ; un rappel du même identifiant déjà programmé pour
     * lui est remplacé. Depuis la console, seules les erreurs répondent (les votes en programment des centaines par jour).
     */
    void programmer(CommandSender demandeur, String saisie, String id) {
        Definition def = plugin.definitions().get(id);
        if (def == null) {
            plugin.textes().envoyer(demandeur, "unknown_reminder", "%id%", id);
            return;
        }
        boolean console = demandeur instanceof ConsoleCommandSender || demandeur instanceof RemoteConsoleCommandSender;
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                pret.get(ATTENTE_CHARGEMENT_S, TimeUnit.SECONDS);
            } catch (Exception e) {
                surFilPrincipal(() -> plugin.textes().envoyer(demandeur, "reminders_unavailable"));
                return;
            }
            NetBus.Found cible;
            try {
                cible = resoudre(saisie);
            } catch (SQLException e) {
                erreur("Table des comptes illisible", e);
                cible = null;
            }
            if (cible == null) {
                surFilPrincipal(() -> plugin.textes().envoyer(demandeur, reseau != null ? "player_not_found" : "player_not_found_local", "%player%", saisie));
                return;
            }
            Rappel nouveau = new Rappel(cible.uuid(), cible.name(), id, System.currentTimeMillis() + def.delaiMs(), false,
                    def.repete(), def.intervalleMs(), def.repetitionsMax(), 0, 0L);
            NetBus.Found trouve = cible;
            base.async(() -> {
                base.ecrire(nouveau);
                return null;
            }).whenComplete((ok, erreur) -> surFilPrincipal(() -> {
                if (erreur != null) {
                    erreur("Programmation d'un rappel impossible", erreur);
                    plugin.textes().envoyer(demandeur, "database_error");
                    return;
                }
                rappels.mettre(nouveau);
                if (reseau != null) {
                    reseau.changed(nouveau.joueur(), nouveau.id());
                    plugin.textes().envoyer(demandeur, "scheduled_network", "%id%", id, "%player%", trouve.name());
                } else if (!console) {
                    plugin.textes().envoyer(demandeur, "scheduled", "%id%", id, "%player%", trouve.name());
                }
            }));
        });
    }

    /**
     * Joueur visé : connecté sur le réseau, sinon compte de la table des comptes, sinon joueur connu de ce serveur. L'UUID
     * est celui du réseau (hors ligne), jamais celui d'une recherche Mojang. Hors du fil principal.
     */
    private NetBus.Found resoudre(String saisie) throws SQLException {
        if (reseau != null) {
            var enLigne = reseau.trouver(saisie);
            if (enLigne.isPresent()) {
                return enLigne.get();
            }
            if (!reseau.tableComptes().isBlank()) {
                String pseudo = base.async(() -> base.pseudoCompte(reseau.tableComptes(), saisie.toLowerCase(Locale.ROOT))).join();
                if (pseudo != null) {
                    return new NetBus.Found(Coupures.uuidHorsLigne(pseudo), pseudo);
                }
            }
        }
        OfflinePlayer joueur = Bukkit.getOfflinePlayer(saisie);
        if (joueur.getName() == null) {
            return null;
        }
        return new NetBus.Found(joueur.getUniqueId(), joueur.getName());
    }

    // ------------------------------------------------------------------ outils

    void surFilPrincipal(Runnable tache) {
        if (plugin.isEnabled()) {
            Bukkit.getScheduler().runTask(plugin, tache);
        }
    }

    private void erreur(String quoi, Throwable e) {
        long maintenant = System.currentTimeMillis();
        if (maintenant - dernierAvertissement > 60_000L) {
            dernierAvertissement = maintenant;
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            plugin.getLogger().warning(quoi + " : " + cause.getMessage());
        }
    }
}
