package com.esci.rewrite.rewrite;

import com.esci.rewrite.model.ProductDoc;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CatalogVocabularyTest {

    private final CatalogVocabulary vocabulary = CatalogVocabulary.build("us", List.of(
            new ProductDoc("p1", "us", "Avent Natural Baby Bottle", "bottle", "Avent", "clear"),
            new ProductDoc("p2", "us", "Waterproof Hiking Jacket", "rain shell", "Decathlon", "blue")
    ));

    @Test
    void correctsASingleEditTypoAgainstTheCatalog() {
        assertEquals("natural", vocabulary.correct("natuaal"));
    }

    @Test
    void doesNotRewriteKnownBrands() {
        assertEquals("avent", vocabulary.correct("avent"));
    }

    @Test
    void doesNotRewriteStopwords() {
        assertEquals("for", vocabulary.correct("for"));
    }

    @Test
    void coverageReflectsCatalogVocabulary() {
        assertTrue(vocabulary.coverage("natural bottle") > vocabulary.coverage("spaceship telescope"));
    }

    @Test
    void tokenizesJapaneseIntoBigrams() {
        assertTrue(CatalogVocabulary.tokenize("防水ジャケット").contains("防水"));
    }
}
