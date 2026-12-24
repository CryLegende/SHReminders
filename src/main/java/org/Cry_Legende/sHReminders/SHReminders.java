package org.Cry_Legende.sHReminders;

import org.Cry_Legende.socle.Socle;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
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
    private volatile Regroupement.Reglage regroupement = Regroupement.Reglage.VIDE;
    private volatile Absence absence = Absence.ETEINTE;
    // Sections lues au démarrage seulement : un reload qui les change le signale
    private Map<String, Object> baseAuDemarrage = Map.of();
    private Map<String, Object> preferencesAuDemarrage = Map.of();

    private Base base;
    private Coupures coupures;
    private Moteur moteur;
    private BukkitTask relectureCoupures;
    private Runnable retirerPlaceholders;

    @Override
    public void onEnable() {
        Socle.demarrer(this);
        try {
            config = ConfigFiles.read(this, "config.yml", "rappels", "regroupement.groupes");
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
        preferencesAuDemarrage = section("preferences");

        try {
            base = Base.ouvrir(config.getConfigurationSection("base-de-donnees"));
        } catch (RuntimeException | LinkageError e) {
            getLogger().log(Level.SEVERE, "Base des rappels inutilisable, plugin arrêté.", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        coupures = new Coupures(base);
        int relecture = Math.max(5, config.getInt("preferences.relecture-secondes", 30));
        relectureCoupures = Bukkit.getScheduler().runTaskTimerAsynchronously(this, () -> coupures.relire().exceptionally(e -> {
            getLogger().fine("Lecture des rappels coupés impossible, dernière liste gardée : " + e.getMessage());
            return null;
        }), 20L, relecture * 20L);

        moteur = new Moteur(this, base);
        getServer().getPluginManager().registerEvents(moteur, this);
        PluginCommand commande = getCommand("shreminders");
        Commande executeur = new Commande(this);
        commande.setExecutor(executeur);
        commande.setTabCompleter(executeur);
        moteur.demarrer();

        if (getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            Placeholders extension = new Placeholders(this);
            extension.register();
            retirerPlaceholders = extension::unregister;
        }
    }

    @Override
    public void onDisable() {
        if (retirerPlaceholders != null) {
            retirerPlaceholders.run();
        }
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

    /** Lit les rappels et la durée du titre de la configuration en cours. */
    private void appliquer() {
        definitions = Definitions.lire(config.getConfigurationSection("rappels"), getLogger());
        regroupement = Regroupement.Reglage.lire(config.getConfigurationSection("regroupement"));
        absence = Absence.lire(config.getString("absence.clic", "/kits"), config.getInt("absence.jours", 3));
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
     * l'identifiant a disparu de config.yml (supprimés).
     */
    void recharger(CommandSender a) {
        YamlConfiguration nouvelleConfig;
        YamlConfiguration nouveauxMessages;
        try {
            nouvelleConfig = ConfigFiles.read(this, "config.yml", "rappels", "regroupement.groupes");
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
                textes.envoyer(a, "reload_orphans_local", "%count%", String.valueOf(orphelins));
            }
            moteur.rappels().refaireFile();
        }
        if (!baseAuDemarrage.equals(section("base-de-donnees"))) {
            textes.envoyer(a, "reload_restart");
        }
        if (!preferencesAuDemarrage.equals(section("preferences"))) {
            textes.envoyer(a, "reload_restart_preferences");
        }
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

    Regroupement.Reglage regroupement() {
        return regroupement;
    }

    Absence absence() {
        return absence;
    }

    Coupures coupures() {
        return coupures;
    }

    Moteur moteur() {
        return moteur;
    }

    /** Texte rendu par %shreminders_next_...% quand le rappel n'a pas de temps restant à montrer. */
    String texteEtat(String cle) {
        String texte = config.getString("placeholder-textes." + cle);
        return texte == null ? "none" : texte;
    }
}
