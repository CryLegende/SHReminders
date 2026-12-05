package org.Cry_Legende.sHReminders;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

/**
 * Le fichier reminders.yml des rappels en attente, repris dans la base au démarrage. Une section par rappel, sous une clé
 * « uuid:identifiant » en base64 ; les entrées les plus anciennes n'ont l'UUID et l'identifiant que dans cette clé.
 */
final class AncienFichier {

    static final String NOM = "reminders.yml";

    /** Ce que contient le fichier : les rappels lus et le nombre d'entrées illisibles. */
    record Lecture(List<Rappel> rappels, int illisibles) {
    }

    private AncienFichier() {
    }

    static Lecture lire(File fichier) throws IOException, InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.load(fichier);
        return lire(yaml);
    }

    static Lecture lire(YamlConfiguration yaml) {
        List<Rappel> rappels = new ArrayList<>();
        int illisibles = 0;
        for (String cle : yaml.getKeys(false)) {
            ConfigurationSection s = yaml.getConfigurationSection(cle);
            if (s == null) {
                illisibles++;
                continue;
            }
            try {
                UUID joueur;
                String id;
                String uuidTexte = s.getString("playerId");
                String idTexte = s.getString("reminderId");
                if (uuidTexte != null && idTexte != null) {
                    joueur = UUID.fromString(uuidTexte);
                    id = idTexte;
                } else {
                    String[] parts = new String(Base64.getDecoder().decode(cle), StandardCharsets.UTF_8).split(":", 2);
                    if (parts.length != 2) {
                        illisibles++;
                        continue;
                    }
                    joueur = UUID.fromString(parts[0]);
                    id = parts[1];
                }
                rappels.add(new Rappel(joueur, s.getString("playerName"), id, s.getLong("mainTriggerTime"),
                        s.getBoolean("mainTriggered"), s.getBoolean("repeatEnabled"), s.getLong("repeatDelay"),
                        s.getInt("maxRepeat"), s.getInt("repeatCount"), s.getLong("nextRepeatTime")));
            } catch (RuntimeException e) {
                illisibles++;
            }
        }
        return new Lecture(rappels, illisibles);
    }
}
