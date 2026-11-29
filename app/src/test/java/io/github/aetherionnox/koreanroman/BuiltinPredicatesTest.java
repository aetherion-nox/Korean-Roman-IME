package io.github.aetherionnox.koreanroman;

import static org.junit.Assert.*;
import io.github.aetherionnox.koreanroman.core.BuiltinPredicates;
import io.github.aetherionnox.koreanroman.core.Conjugator;
import io.github.aetherionnox.koreanroman.core.Romanizer;
import org.junit.Test;

public class BuiltinPredicatesTest {
    @Test public void builtinsHaveExpectedPoliteForms() {
        String[][] words = {{"하다","해요"},{"되다","돼요"},{"시키다","시켜요"},{"이다","이에요"},
                {"아니다","아니에요"},{"있다","있어요"},{"없다","없어요"},{"스럽다","스러워요"},
                {"답다","다워요"},{"롭다","로워요"},{"같다","같아요"},{"거리다","거려요"},
                {"대다","대요"},{"뜨리다","뜨려요"},{"지다","져요"},{"먹다","먹어요"},
                {"듣다","들어요"},{"걷다","걸어요"},{"돕다","도와요"},{"춥다","추워요"},
                {"짓다","지어요"},{"모르다","몰라요"},{"쓰다","써요"},{"살다","살아요"},
                {"그렇다","그래요"},{"공부하다","공부해요"},{"운동하다","운동해요"},
                {"사랑스럽다","사랑스러워요"},{"자유롭다","자유로워요"}};
        for (String[] word : words) {
            var entry = BuiltinPredicates.find(word[0]);
            assertNotNull(word[0], entry);
            assertTrue(word[0], Conjugator.forms(word[0], entry.pos(), entry.forms(),
                    Conjugator.Style.POLITE, false).contains(new Conjugator.Form("现在形", word[1])));
        }
    }

    @Test public void nounsAndEndingAreNotPredicates() {
        assertNull(BuiltinPredicates.find("바다"));
        assertNull(BuiltinPredicates.find("마다"));
        assertNull(BuiltinPredicates.find("다"));
        assertTrue(BuiltinPredicates.ENDINGS.contains("으니까"));
        for (Romanizer.Scheme scheme : Romanizer.Scheme.values()) {
            assertEquals("하다", BuiltinPredicates.romanAlias("hada", scheme));
            assertNull(BuiltinPredicates.romanAlias("bada", scheme));
        }
    }
}
