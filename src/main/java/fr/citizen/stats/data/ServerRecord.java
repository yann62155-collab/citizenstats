package fr.citizen.stats.data;

/** Données générales du serveur. */
public final class ServerRecord {
    public int schema = 1;
    /** Date de mise en service de CitizenStats (début du suivi). */
    public long trackingStart;
    public boolean whitelistImported;
    public int recordConcurrent;
    public long recordAt;
    public long totalConnections;
    /** Joueurs inactifs déjà contactés par le staff : pseudo normalisé → date. */
    public java.util.Map<String, Long> contacted = new java.util.HashMap<>();
    /** Groupes suivis à la main (mancies...) : nom du groupe → membres. */
    public java.util.Map<String, java.util.List<GroupMember>> groups = new java.util.LinkedHashMap<>();
    /** Tickets d'absence ouverts : identifiant Discord du joueur → salon. */
    public java.util.Map<String, TicketInfo> tickets = new java.util.HashMap<>();
    /** Absences justifiées (grade « Absent ») : identifiant Discord → absence. */
    public java.util.Map<String, JustifiedAbsence> justified = new java.util.HashMap<>();
    /** Grade « Absent » et salon « je ne suis plus absent » créés ou retrouvés sur Discord. */
    public String absentRoleId = "";
    public String returnChannelId = "";
    public String returnMessageId = "";

    public ServerRecord() { }
}
