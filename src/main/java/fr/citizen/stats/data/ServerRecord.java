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

    public ServerRecord() { }
}
