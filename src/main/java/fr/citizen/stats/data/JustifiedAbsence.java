package fr.citizen.stats.data;

/** Absence justifiée : le joueur a le grade « Absent » sur Discord. */
public final class JustifiedAbsence {
    public String discordId = "";
    public String name = "";
    /** Début de l'absence (ou date où le grade a été vu sur Discord). */
    public long since;
    /** Date de retour prévue (AAAA-MM-JJ), vide si inconnue. */
    public String returnDate = "";
    public String reason = "";
    /** Dernière vérification par le staff : une nouvelle vérification est demandée après absence_check_days jours. */
    public long lastCheck;
    /** "panel" (donnée depuis le site) ou "discord" (grade donné à la main sur Discord). */
    public String source = "panel";

    public JustifiedAbsence() { }
}
