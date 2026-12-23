package fr.citizen.stats.data;

/** Membre ajouté à la main dans un groupe suivi (ex. une mancie). */
public final class GroupMember {
    /** Compte Discord du joueur (peut être vide si ajouté par pseudo Minecraft). */
    public String discordId = "";
    /** Pseudo Minecraft, si le joueur a été ajouté ainsi ou si aucun lien Discord n'existe. */
    public String minecraft = "";
    /** Ce que le responsable a saisi. */
    public String label = "";
    public long addedAt;

    public GroupMember() { }
}
