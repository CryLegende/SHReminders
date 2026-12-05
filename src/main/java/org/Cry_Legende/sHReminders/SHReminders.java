package org.Cry_Legende.sHReminders;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.permissions.Permission;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.Map;
import java.util.logging.Level;

/**
 * Rappels programmés par joueur, même hors ligne : à l'échéance, une commande console et, si le joueur est là, un titre,
 * un message, une barre d'action et un son, éventuellement répétés. Les rappels en attente sont en base MariaDB.
 */
public final class SHReminders extends JavaPlugin {

    private volatile FileConfiguration config;
    private volatile Textes textes;
    private volatile Definitions definitions = Definitions.vide();
    private volatile Affichage.Temps tempsTitre = new Affichage.Temps(10, 70, 20);
    // Sections lues au démarrage seulement : un reload qui les change le signale
    private Map<String, Object> baseAuDemarrage = Map.of();
    private Map<String, Object> reseauAuDemarrage = Map.of();
    private Map<String, Object> preferencesAuDemarrage = Map.of();

    private Base base;
    private Coupures coupures;
    private Moteur moteur;
    private BukkitTask relectureCoupures;

    @Override
    public void onEnable() {
        declarerPermissions();
        try {
            config = ConfigFiles.read(this, "config.yml", "rappels");
        } catch (ConfigFiles.ReadError e) {
            getLogger().severe(e.file() + " illisible, plugin arrêté : " + e.detail());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        try {
            textes = new Textes(ConfigFiles.read(this, "messages.yml"));
        } catch (ConfigFiles.ReadError e) {
            getLogger().severe(e.file() + " illisible, textes du jar utilisés : " + e.detail());
            textes = new Textes(ConfigFiles.bundled(this, "messages.yml"));
        }
        appliquer();
        baseAuDemarrage = section("base-de-donnees");
        reseauAuDemarrage = section("reseau");
        preferencesAuDemarrage = section("preferences");

        try {
            base = Base.ouvrir(config.getConfigurationSection("base-de-donnees"));
        } catch (RuntimeException | LinkageError e) {
            getLogger().log(Level.SEVERE, "Base des rappels inutilisable, plugin arrêté.", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        Reseau reseau = null;
        if (config.getBoolean("reseau.actif", true) && getServer().getPluginManager().isPluginEnabled("SHNetwork")) {
            try {
                reseau = Reseau.ouvrir(config.getString("reseau.canal", "shreminders"), config.getString("reseau.table-comptes", ""));
                getLogger().info("SHNetwork détecté : rappels partagés, chaque rappel déclenché une seule fois pour tout le réseau.");
            } catch (RuntimeException | LinkageError e) {
                // sans cela, chaque serveur lancerait les commandes de ses propres rappels
                getLogger().log(Level.SEVERE, "SHNetwork présent mais mode réseau inutilisable, plugin arrêté.", e);
                base.fermer(1);
                base = null;
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
        }

        coupures = new Coupures(base);
        int relecture = Math.max(5, config.getInt("preferences.relecture-secondes", 30));
        relectureCoupures = Bukkit.getScheduler().runTaskTimerAsynchronously(this, () -> coupures.relire().exceptionally(e -> {
            getLogger().fine("Lecture des rappels coupés impossible, dernière liste gardée : " + e.getMessage());
            return null;
        }), 20L, relecture * 20L);

        moteur = new Moteur(this, base, reseau);
        getServer().getPluginManager().registerEvents(moteur, this);
        PluginCommand commande = getCommand("shreminders");
        Commande executeur = new Commande(this);
        commande.setExecutor(executeur);
        commande.setTabCompleter(executeur);
        moteur.demarrer();

        if (getServer().getPluginManager().getPlugin("PlaceholderAPI") != null) {
            new Placeholders(this).register();
        }
    }

    @Override
    public void onDisable() {
        if (relectureCoupures != null) {
            relectureCoupures.cancel();
        }
        if (moteur != null) {
            moteur.arreter();
        }
        if (base != null) {
            // les écritures déjà demandées vont au bout
            base.fermer(10);
        }
    }

    /** Les permissions de plugin.yml, déclarées aussi quand le plugin est chargé à chaud. */
    private void declarerPermissions() {
        PluginManager pm = getServer().getPluginManager();
        for (Permission p : getPluginMeta().getPermissions()) {
            if (pm.getPermission(p.getName()) == null) {
                pm.addPermission(p);
            }
        }
    }

    /** Lit les rappels et la durée du titre de la configuration en cours. */
    private void appliquer() {
        definitions = Definitions.lire(config.getConfigurationSection("rappels"), getLogger());
        tempsTitre = new Affichage.Temps(config.getInt("titre.fondu-entree-ticks"), config.getInt("titre.duree-ticks"),
                config.getInt("titre.fondu-sortie-ticks"));
    }

    private Map<String, Object> section(String chemin) {
        ConfigurationSection s = config.getConfigurationSection(chemin);
        return s == null ? Map.of() : s.getValues(true);
    }

    /**
     * /shreminders reload. config.yml et messages.yml sont lus avant tout remplacement : un fichier illisible annule le
     * rechargement et l'ancienne configuration reste active. Les rappels en attente ne sont pas touchés, sauf ceux dont
     * l'identifiant a disparu de config.yml (supprimés sur un serveur seul).
     */
    void recharger(CommandSender a) {
        YamlConfiguration nouvelleConfig;
        YamlConfiguration nouveauxMessages;
        try {
            nouvelleConfig = ConfigFiles.read(this, "config.yml", "rappels");
            nouveauxMessages = ConfigFiles.read(this, "messages.yml");
        } catch (ConfigFiles.ReadError e) {
            getLogger().severe("Rechargement annulé, " + e.file() + " illisible : " + e.detail());
            textes.envoyer(a, "reload_error", "%file%", e.file(), "%error%", e.detail());
            return;
        }
        config = nouvelleConfig;
        textes = new Textes(nouveauxMessages);
        appliquer();
        textes.envoyer(a, "reloaded", "%count%", String.valueOf(definitions.nombre()));

        if (moteur.charge()) {
            int orphelins = moteur.retirerOrphelins();
            if (orphelins > 0) {
                textes.envoyer(a, moteur.enReseau() ? "reload_orphans_network" : "reload_orphans_local", "%count%", String.valueOf(orphelins));
            }
            moteur.rappels().refaireFile();
        }
        if (!baseAuDemarrage.equals(section("base-de-donnees")) || !reseauAuDemarrage.equals(section("reseau"))) {
            textes.envoyer(a, "reload_restart");
        }
        if (!preferencesAuDemarrage.equals(section("preferences"))) {
            textes.envoyer(a, "reload_restart_preferences");
        }
    }

    /** /shreminders import : reprend reminders.yml dans la base, s'il est encore là. */
    void reprendre(CommandSender a) {
        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            long[] compte;
            try {
                compte = moteur.reprendreAncienFichier(a);
            } catch (RuntimeException e) {
                getLogger().log(Level.WARNING, "Reprise de " + AncienFichier.NOM + " impossible.", e);
                moteur.surFilPrincipal(() -> textes.envoyer(a, "import_error"));
                return;
            }
            if (compte == null) {
                moteur.surFilPrincipal(() -> textes.envoyer(a, "import_none"));
                return;
            }
            moteur.annoncerRelecture();
            moteur.toutRelire().whenComplete((ok, e) -> moteur.surFilPrincipal(() -> textes.envoyer(a, "import_success",
                    "%IMPORTED%", String.valueOf(compte[0]), "%PRESENT%", String.valueOf(compte[1]))));
        });
    }

    @Override
    public FileConfiguration getConfig() {
        FileConfiguration c = config;
        return c != null ? c : super.getConfig();
    }

    Textes textes() {
        return textes;
    }

    Definitions definitions() {
        return definitions;
    }

    Affichage.Temps tempsTitre() {
        return tempsTitre;
    }

    Coupures coupures() {
        return coupures;
    }

    Moteur moteur() {
        return moteur;
    }

    /** Texte rendu par %shreminders_next_...% quand le rappel n'a pas de temps restant à montrer. */
    String texteEtat(String cle) {
        return config.getString("placeholder-textes." + cle, "none");
    }
}
