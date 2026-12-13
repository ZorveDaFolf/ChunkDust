package dev.zorve.chunkdust.region;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class RegionPosTest {

    @ParameterizedTest
    @CsvSource({
            "r.0.0.mca, 0, 0",
            "r.-1.-1.mca, -1, -1",
            "r.-12.5.mca, -12, 5",
            "r.3.-7.mca, 3, -7",
            "r.58593.-58594.mca, 58593, -58594",
            "r.999999999.-999999999.mca, 999999999, -999999999"})
    void parsesRegionFileNames(String name, int x, int z) {
        assertEquals(Optional.of(new RegionPos(x, z)), RegionPos.parseFileName(name));
        assertEquals(name, new RegionPos(x, z).fileName());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "r.1.mca", "r.a.b.mca", "r.1.2.mcc", "r.1.2.b_linear", "r.1.2.linear", "r.1.2.mca.tmp",
            "r.1.2.mca.bak", "r.1.2.MCA", "R.1.2.mca", "c.1.2.mcc", "r..2.mca", "r.1..mca", "r.1.2.3.mca",
            "r.+1.2.mca", "r.1.2", "r.1.2.", ".r.1.2.mca", "r. 1.2.mca", "r.1.2.mca ", " r.1.2.mca", "",
            "r.--1.2.mca", "r.1-.2.mca", "r.1.2.mca/", "r.1234567890.0.mca", "r.0.-1234567890.mca",
            "r.١.٢.mca", "r.1.2.mcr", "r.1.2.mca\n"})
    void rejectsOtherNames(String name) {
        assertEquals(Optional.empty(), RegionPos.parseFileName(name), "'" + name + "' should be rejected");
    }

    @ParameterizedTest
    @ValueSource(strings = {"r.01.0.mca", "r.-0.0.mca", "r.0.-0.mca", "r.007.-002.mca", "r.00.00.mca"})
    void rejectsNamesThatDoNotRoundTrip(String name) {
        Optional<RegionPos> pos = RegionPos.parseFileName(name);
        assertTrue(pos.isEmpty() || pos.get().fileName().equals(name),
                name + " parsed to " + pos + " whose file name is " + pos.map(RegionPos::fileName).orElse(null));
    }

    @Test
    void namesThatParseAlwaysRoundTripForCanonicalInput() {
        for (int x = -70; x <= 70; x += 7) {
            for (int z = -70; z <= 70; z += 11) {
                RegionPos pos = new RegionPos(x, z);
                assertEquals(Optional.of(pos), RegionPos.parseFileName(pos.fileName()));
            }
        }
    }

    @ParameterizedTest
    @CsvSource({
            "0, 0, 0",
            "31, 0, 31",
            "0, 1, 32",
            "31, 31, 1023",
            "32, 32, 0",
            "-1, -1, 1023",
            "-32, -32, 0",
            "-1, 0, 31",
            "0, -1, 992",
            "-33, -33, 1023",
            "33, -2, 961",
            "1874999, -1875000, 279"})
    void chunkIndex(int chunkX, int chunkZ, int index) {
        assertEquals(index, RegionPos.chunkIndex(chunkX, chunkZ));
    }

    @Test
    void chunkIndexAndChunkCoordsAreInverse() {
        for (int rx = -3; rx <= 3; rx++) {
            for (int rz = -3; rz <= 3; rz++) {
                RegionPos region = new RegionPos(rx, rz);
                boolean[] seen = new boolean[1024];
                for (int index = 0; index < 1024; index++) {
                    int cx = region.chunkX(index);
                    int cz = region.chunkZ(index);
                    assertEquals(region, RegionPos.ofChunk(cx, cz), "index " + index + " of " + region);
                    assertEquals(index, RegionPos.chunkIndex(cx, cz));
                    seen[index] = true;
                }
                for (boolean s : seen) {
                    assertTrue(s);
                }
            }
        }
    }

    @Test
    void negativeRegionCorners() {
        RegionPos region = new RegionPos(-1, -1);
        assertEquals(-32, region.chunkX(0));
        assertEquals(-32, region.chunkZ(0));
        assertEquals(-1, region.chunkX(1023));
        assertEquals(-1, region.chunkZ(1023));
        assertEquals(-1, region.chunkX(31));
        assertEquals(-32, region.chunkZ(31));
        assertEquals(-32, region.chunkX(992));
        assertEquals(-1, region.chunkZ(992));
    }

    @ParameterizedTest
    @CsvSource({"0, 0, 0, 0", "31, 31, 0, 0", "32, 0, 1, 0", "-1, -1, -1, -1", "-32, -33, -1, -2",
            "-33, 64, -2, 2", "1874999, -1875000, 58593, -58594"})
    void ofChunk(int chunkX, int chunkZ, int regionX, int regionZ) {
        assertEquals(new RegionPos(regionX, regionZ), RegionPos.ofChunk(chunkX, chunkZ));
    }
}
