package ch.nutrisnap.app.data.db

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.GZIPInputStream

class FoodCatalogTest {

    private val asset = File("src/main/assets/${FoodCatalog.ASSET}.gz")

    /**
     * Beim Bauen entpackt Android `.gz`-Beilagen und streicht die Endung. Solange die App den Namen mit
     * Endung öffnete, lag der Katalog zwar in der APK, kam aber nie in der Suche an.
     */
    @Test
    fun `Name in der App ist der Name im Repo ohne gz`() {
        assertTrue("Katalog fehlt: $asset", asset.exists())
        assertTrue(!FoodCatalog.ASSET.endsWith(".gz"))
    }

    @Test
    fun `jede Zeile trägt die Felder, die der Aufbau voraussetzt`() {
        GZIPInputStream(asset.inputStream()).bufferedReader().useLines { lines ->
            for (line in lines.take(2000)) {
                assertTrue(line.take(80), "\"name\":\"" in line && "\"caloriesPer100g\":" in line)
            }
        }
    }
}
