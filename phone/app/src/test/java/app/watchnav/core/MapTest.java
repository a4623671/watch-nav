package app.watchnav.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.zip.GZIPOutputStream;
import org.json.JSONObject;
import org.junit.Test;

public class MapTest {
    private static String[] tags(String... t) {
        return t;
    }

    private static byte[] sample() {
        return new TileMaker()
            .add("transportation", 2, tags("class", "primary"), 100, 500, 3000, 500)
            .add("transportation", 2, tags("class", "minor"), 200, 100, 200, 900)
            .add("transportation", 2, tags("class", "service", "service", "parking_aisle"), 10, 10, 500, 10)
            .add("transportation", 2, tags("class", "rail"), 0, 700, 1000, 700)
            .add("water", 3, tags("class", "river"), 900, 0, 1300, 0, 1300, 1000, 900, 1000)
            .add("landcover", 3, tags("class", "ice"), 0, 0, 800, 0, 800, 800, 0, 800)
            .add("building", 3, tags("x", "y"), 0, 0, 800, 0, 800, 800, 0, 800)
            .add("poi", 1, tags("class", "railway", "subclass", "station", "name", "札幌"), 400, 600)
            .add("poi", 1, tags("class", "shop", "subclass", "convenience", "name", "店"), 410, 600)
            .bytes();
    }

    @Test
    public void cutsATileIntoSquares() throws Exception {
        JSONObject s = new MapTile(sample()).square(0, 0);
        assertEquals("[[0,100,500,924,0],[2,200,100,0,800],[5,0,700,1000,0]]", s.getJSONArray("r").toString());
        assertEquals("[[\"札幌\",400,600]]", s.getJSONArray("l").toString());
        assertEquals(1, s.getJSONArray("a").length());
        assertEquals(0, s.getJSONArray("a").getJSONArray(0).getInt(0));
        JSONObject next = new MapTile(sample()).square(1, 0);
        assertEquals("the same road goes on in the next square", "[[0,0,500,1024,0]]", next.getJSONArray("r").toString());
    }

    @Test
    public void footpathsGetTheNameOfTheRoadBeside() {
        MapTile t = new MapTile(new TileMaker()
            .add("transportation_name", 2, tags("class", "primary", "name", "北1条通"), 0, 500, 4000, 500)
            .add("transportation_name", 2, tags("class", "minor", "name", "駅前通"), 1000, 0, 1000, 4000).bytes());
        assertEquals("北1条通", t.street(1010, 530, 1, 0.1, 60));
        assertEquals("駅前通", t.street(1010, 530, 0, -1, 60));
        assertEquals("too far", "", t.street(2000, 700, 1, 0, 60));
        assertEquals("crosses it", "", t.street(3000, 510, 0, 1, 60));
    }

    @Test
    public void clippingKeepsEveryPartOfAWindingLine() {
        List<int[]> parts = MapTile.clipLine(new int[] {-100, 100, 200, 100, 200, 2000, 400, 2000, 400, 100}, 0, 0);
        assertEquals(2, parts.size());
        assertArrayEquals(new int[] {0, 100, 200, 100, 200, 1024}, parts.get(0));
        assertArrayEquals(new int[] {400, 1024, 400, 100}, parts.get(1));
    }

    @Test
    public void simplifyDropsOnlyWhatCannotBeSeen() {
        assertArrayEquals(new int[] {0, 0, 100, 0, 100, 100}, MapTile.simplify(new int[] {0, 0, 50, 2, 100, 0, 101, 50, 100, 100}, 4));
    }

    @Test(expected = IllegalArgumentException.class)
    public void brokenTileIsRefused() {
        new MapTile(java.util.Arrays.copyOf(sample(), 40));
    }

    @Test
    public void fromFarAwayOnlyBigRoadsWaterAndTowns() throws Exception {
        byte[] tile = new TileMaker()
            .add("transportation", 2, tags("class", "trunk"), 100, 1000, 4096, 1000)
            .add("transportation", 2, tags("class", "tertiary"), 100, 1200, 1000, 1200)
            .add("transportation", 2, tags("class", "minor"), 100, 1400, 1000, 1400)
            .add("water", 3, tags("class", "river"), 0, 0, 800, 0, 800, 800, 0, 800)
            .add("landcover", 3, tags("class", "wood"), 0, 0, 800, 0, 800, 800, 0, 800)
            .add("place", 1, tags("class", "town", "name", "淡水"), 400, 600)
            .add("poi", 1, tags("class", "railway", "subclass", "station", "name", "站"), 400, 600).bytes();
        JSONObject s = new MapTile(tile, true).square(0, 0);
        assertEquals("half the scale, no small streets", "[[0,50,500,974,0],[2,50,600,450,0]]", s.getJSONArray("r").toString());
        assertEquals(1, s.getJSONArray("a").length());
        assertEquals("[[\"淡水\",200,300]]", s.getJSONArray("l").toString());
        FakeWeb web = new FakeWeb().on("https://tiles.openfreemap.org/planet", "{\"tiles\":[\"https://t.example/{z}/{x}/{y}.pbf\"]}").on("https://t.example/", 200, tile, null);
        MapStore store = new MapStore(web, Files.createTempDirectory("far").toFile());
        assertEquals(2, store.square("13_6860_3506").getJSONArray("r").length());
        assertEquals(1, store.square("13_6861_3506").getJSONArray("r").length());
        assertEquals("https://t.example/12/3430/1753.pbf", web.asked.get(1));
        store.square("10_857_438");
        assertEquals("https://t.example/9/428/219.pbf", web.asked.get(2));
        for (String bad : new String[] {"12_1_1", "13_8192_0", "1", "13_1_1_1", "x_1"}) {
            try {
                store.square(bad);
                org.junit.Assert.fail(bad);
            } catch (IllegalArgumentException expected) {
                // refused
            }
        }
    }

    @Test
    public void longRoutesLoseOnlyPointsOnStraightLines() throws Exception {
        JSONObject way = Routes.light(new JSONObject("{\"pts\":[[25,121],[25.001,121.000001],[25.002,121],[25.002,121.001],[25.002,121.002],[25.003,121.002]],"
            + "\"steps\":[{\"i\":2,\"k\":\"R\",\"name\":\"\"},{\"i\":3,\"k\":\"SR\",\"name\":\"\"},{\"i\":5,\"k\":\"END\",\"name\":\"\"}]}"));
        assertEquals("the point of every turn stays", 5, way.getJSONArray("pts").length());
        int[] at = new int[3];
        for (int i = 0; i < 3; i++) at[i] = way.getJSONArray("steps").getJSONObject(i).getInt("i");
        assertArrayEquals(new int[] {1, 2, 4}, at);
    }

    @Test
    public void storeDownloadsOnceUnzipsAndWorksOffline() throws Exception {
        ByteArrayOutputStream zipped = new ByteArrayOutputStream();
        try (GZIPOutputStream z = new GZIPOutputStream(zipped)) {
            z.write(sample());
        }
        assertArrayEquals(sample(), Web.unzip(zipped.toByteArray()));
        FakeWeb web = new FakeWeb().on("https://tiles.openfreemap.org/planet", "{\"tiles\":[\"https://tiles.openfreemap.org/planet/v1/{z}/{x}/{y}.pbf\"]}")
            .on("https://tiles.openfreemap.org/planet/v1/14/14624/", 200, sample(), null);
        File dir = Files.createTempDirectory("maps").toFile();
        MapStore store = new MapStore(web, dir);
        store.square("58496_24092");
        store.square("58497_24092");
        assertEquals(2, web.asked.size());
        assertEquals("https://tiles.openfreemap.org/planet/v1/14/14624/6023.pbf", web.asked.get(1));
        MapStore offline = new MapStore(new FakeWeb(), dir);
        assertTrue(offline.square("58496_24092").getJSONArray("r").length() > 0);
        try {
            offline.square("1_1");
            org.junit.Assert.fail();
        } catch (IOException expected) {
            // no network and never seen
        }
    }
}
