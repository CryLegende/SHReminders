package org.Cry_Legende.sHReminders;

import org.Cry_Legende.sHReminders.Definitions.Definition;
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
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.nio.file.Files;
import java.util.Collection;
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
 * joueur est sur ce serveur ; sinon elle attend sa connexion. La base décide.
 */
final class Moteur implements Listener {

    private static final long REESSAI_MS = 10_000L;
    private static final int ATTENTE_CHARGEMENT_S = 15;

    private final SHReminders plugin;
    private final Base base;
    private final Rappels rappels = new Rappels();
    /** Terminé quand les rappels sont chargés ; une programmation lancée avant attend. */
    private final CompletableFuture<Void> pret = new CompletableFuture<>();
    private final Set<String> orphelinsSignales = ConcurrentHashMap.newKeySet();
    private volatile boolean ferme;
    private volatile long dernierAvertissement;
    private BukkitTask horloge;
    private final Regroupement regroupement;
    /** Ligne « pendant votre absence » déjà lue, gardée jusqu'au départ du joueur. */
    private final java.util.Map<UUID, String> absencesDites = new ConcurrentHashMap<>();

    Moteur(SHReminders plugin, Base base) {
        this.plugin = plugin;
        this.base = base;
        this.regroupement = new Regroupement(plugin);
    }

    Rappels rappels() {
        return rappels;
    }

    boolean charge() {
        return pret.isDone() && !pret.isCompletedExceptionally();
    }

    // ------------------------------------------------------------------ démarrage et arrêt

    /** Prépare la base, reprend reminders.yml s'il existe, charge les rappels et lance le planificateur. */
    void demarrer() {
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
                    // les rappels manqués devenus trop vieux ne seront jamais dits
                    long limite = System.currentTimeMillis() - plugin.absence().ageMs();
                    oublierManques(rappels.tous().stream().filter(r -> Absence.manque(r) && r.echeance() < limite).toList());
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

    /**
     * Identifiants en attente que config.yml ne décrit plus. Aucun si elle ne décrit aucun rappel : c'est une section perdue ou mal
     * écrite, pas un choix, et les rappels servent aussi de délai aux kits.
     */
    static Set<String> orphelins(Collection<Rappel> enAttente, Definitions defs) {
        Set<String> ids = new HashSet<>();
        if (defs.nombre() > 0) {
            for (Rappel r : enAttente) {
                if (!defs.contient(r.id())) {
                    ids.add(r.id());
                }
            }
        }
        return ids;
    }

    /** Rappels dont l'identifiant n'est plus dans config.yml : supprimés. */
    int retirerOrphelins() {
        List<Rappel> tous = rappels.tous();
        if (plugin.definitions().nombre() == 0 && !tous.isEmpty()) {
            plugin.getLogger().severe("config.yml ne décrit aucun rappel (section « rappels » vide ou mal écrite ?) : les " + tous.size()
                    + " rappels en attente sont gardés, aucun ne part.");
        }
        Set<String> ids = orphelins(tous, plugin.definitions());
        int n = 0;
        for (Rappel r : tous) {
            if (ids.contains(r.id())) {
                n++;
                rappels.retirer(r);
            }
        }
        for (String id : ids) {
            plugin.getLogger().warning("Le rappel « " + id + " » n'a plus de configuration : ses rappels en attente sont supprimés.");
            base.async(() -> base.supprimerId(id)).exceptionally(e -> {
                erreur("Suppression des rappels « " + id + " » impossible", e);
                return null;
            });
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

    @EventHandler(priority = EventPriority.MONITOR)
    public void depart(PlayerQuitEvent event) {
        regroupement.oublier(event.getPlayer().getUniqueId());
        absencesDites.remove(event.getPlayer().getUniqueId());
    }

    private void reclamerPrincipal(Rappel r, Definition def, long maintenant) {
        long prochaine = r.repete() ? maintenant + r.intervalleMs() : 0L;
        // joueur absent : la ligne du rappel reste en base, passée, pour être dite à sa connexion
        boolean garder = plugin.absence().concerne(def) && Bukkit.getPlayer(r.joueur()) == null;
        // à l'arrêt, une réclamation pas encore partie attend le prochain démarrage plutôt que d'être perdue
        base.async(() -> ferme ? null : garder ? base.garder(r) : base.reclamerPrincipal(r, prochaine)).whenComplete((gagne, erreur) -> surFilPrincipal(() -> {
            if (gagne == null && erreur == null) {
                return;
            }
            if (erreur != null) {
                erreur("Déclenchement d'un rappel impossible", erreur);
                rappels.reporter(r, System.currentTimeMillis() + REESSAI_MS);
            } else if (gagne) {
                principalGagne(r, def, prochaine, garder);
            } else {
                // reprogrammé entre-temps : on relit
                relire(r);
            }
        }));
    }

    private void principalGagne(Rappel r, Definition def, long prochaine, boolean garde) {
        Player joueur = Bukkit.getPlayer(r.joueur());
        String pseudo = pseudo(r, joueur);
        if (!def.commande().isEmpty() && pseudo != null) {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), Textes.couleurs(def.commande()).replace("%player%", pseudo));
        }
        Rappel passe = r.repete() || garde ? r.principalPasse(prochaine) : null;
        rappels.remplacer(r, passe);
        if (joueur != null) {
            montrer(joueur, def, false);
            // revenu entre-temps : il vient de le voir
            if (garde && passe != null) {
                oublierManques(java.util.List.of(passe));
            }
        }
    }

    /**
     * La ligne « pendant votre absence » du joueur (vide : rien). Dite une fois : la première lecture retire les rappels
     * manqués de la base, la ligne reste la même jusqu'à son départ.
     */
    String absence(UUID joueur) {
        String dite = absencesDites.get(joueur);
        if (dite != null) {
            return dite;
        }
        if (!Bukkit.isPrimaryThread() || !charge() || Bukkit.getPlayer(joueur) == null) {
            return "";
        }
        List<Rappel> manques = rappels.duJoueur(joueur).stream().filter(Absence::manque).toList();
        if (manques.isEmpty()) {
            return "";
        }
        // un groupe coupé par le joueur ne se dit pas non plus à la connexion
        Coupures coupures = plugin.coupures();
        List<Rappel> voulus = manques.stream().filter(r -> {
            Definition def = plugin.definitions().get(r.id());
            return coupures == null || def == null || !coupures.coupe(joueur, def.groupe());
        }).toList();
        List<String> noms = plugin.absence().aDire(voulus, plugin.definitions()::get, System.currentTimeMillis());
        oublierManques(manques);
        if (noms.isEmpty()) {
            return "";
        }
        String texte = Textes.couleurs(noms.size() == 1 ? plugin.textes().texte("absence_un", "%kit%", noms.get(0))
                : plugin.textes().texte("absence", "%count%", String.valueOf(noms.size())));
        absencesDites.put(joueur, texte);
        return texte;
    }

    /** Retire des rappels manqués, en mémoire et en base ; un rappel reprogrammé entre-temps n'est pas touché. */
    private void oublierManques(List<Rappel> manques) {
        manques.forEach(rappels::retirer);
        base.async(() -> {
            for (Rappel r : manques) {
                base.oublierManque(r);
            }
            return null;
        }).exceptionally(e -> {
            erreur("Suppression d'un rappel déjà dit impossible", e);
            return null;
        });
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
                rappels.remplacer(r, derniere ? null : r.repetitionFaite(prochaine));
                if (joueur != null) {
                    if (!def.commandeRepetition().isEmpty()) {
                        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), Textes.couleurs(def.commandeRepetition()).replace("%player%", joueur.getName()));
                    }
                    montrer(joueur, def, true);
                }
            } else {
                relire(r);
            }
        }));
    }

    /** Pseudo pour la commande : en ligne ici, sinon celui de la programmation, sinon le dernier connu. */
    private String pseudo(Rappel r, Player joueur) {
        if (joueur != null) {
            return joueur.getName();
        }
        if (r.pseudo() != null) {
            return r.pseudo();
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
        regroupement.montrer(joueur, def, repetition, rappels.duJoueur(joueur.getUniqueId()));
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

    /** Relit tous les rappels de la base. */
    CompletableFuture<Void> toutRelire() {
        return base.async(base::charger).thenAccept(charges -> surFilPrincipal(() -> {
            rappels.remplacerTout(charges);
            retirerOrphelins();
        }));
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
        Player present = Bukkit.getPlayerExact(saisie);
        if (present != null && charge()) {
            // tout de suite : un kit que son rappel referme ne doit pas pouvoir être repris pendant que la base écrit
            poser(demandeur, def, new Found(present.getUniqueId(), present.getName()));
            return;
        }
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                pret.get(ATTENTE_CHARGEMENT_S, TimeUnit.SECONDS);
            } catch (Exception e) {
                surFilPrincipal(() -> plugin.textes().envoyer(demandeur, "reminders_unavailable"));
                return;
            }
            Found cible = resoudre(saisie);
            if (cible == null) {
                surFilPrincipal(() -> plugin.textes().envoyer(demandeur, "player_not_found_local", "%player%", saisie));
                return;
            }
            surFilPrincipal(() -> poser(demandeur, def, cible));
        });
    }

    /** Le rappel compte dès maintenant, en mémoire ; la base l'écrit ensuite. */
    private void poser(CommandSender demandeur, Definition def, Found cible) {
        Rappel nouveau = new Rappel(cible.uuid(), cible.name(), def.id(), System.currentTimeMillis() + def.delaiMs(), false,
                def.repete(), def.intervalleMs(), def.repetitionsMax(), 0, 0L);
        rappels.mettre(nouveau);
        ecrire(nouveau, demandeur);
    }

    /** Écrit un rappel en base, et réessaie tant qu'elle ne répond pas et que ce rappel compte encore. {@code demandeur} null : nouvel essai. */
    private void ecrire(Rappel rappel, CommandSender demandeur) {
        base.async(() -> {
            base.ecrire(rappel);
            return null;
        }).whenComplete((ok, erreur) -> surFilPrincipal(() -> {
            if (erreur != null) {
                erreur("Écriture d'un rappel impossible, nouvel essai dans " + REESSAI_MS / 1000 + " s", erreur);
                if (demandeur != null) {
                    plugin.textes().envoyer(demandeur, "database_error");
                }
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (rappels.actuel(rappel)) {
                        ecrire(rappel, null);
                    }
                }, REESSAI_MS / 50);
            } else if (demandeur != null && !(demandeur instanceof ConsoleCommandSender || demandeur instanceof RemoteConsoleCommandSender)) {
                plugin.textes().envoyer(demandeur, "scheduled", "%id%", rappel.id(), "%player%", rappel.pseudo());
            }
        }));
    }

    /** Joueur visé : son UUID (hors ligne) et son pseudo avec sa casse. */
    private record Found(UUID uuid, String name) {
    }

    /**
     * Joueur visé : joueur connu de ce serveur. L'UUID est celui d'un joueur hors ligne, jamais celui d'une recherche
     * Mojang. Hors du fil principal.
     */
    private Found resoudre(String saisie) {
        OfflinePlayer joueur = Bukkit.getOfflinePlayer(saisie);
        if (joueur.getName() == null) {
            return null;
        }
        return new Found(joueur.getUniqueId(), joueur.getName());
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
