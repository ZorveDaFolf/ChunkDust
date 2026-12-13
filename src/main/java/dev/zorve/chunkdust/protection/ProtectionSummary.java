package dev.zorve.chunkdust.protection;

/**
 * How many areas one protection source contributed to a scan, for reports.
 *
 * @param id      source id, e.g. {@code griefdefender}
 * @param name    display name, e.g. {@code GriefDefender}
 * @param areas   number of areas (claims, zones, points ...) before padding
 * @param padding extra chunks kept around each area
 */
public record ProtectionSummary(String id, String name, int areas, int padding) {
}
