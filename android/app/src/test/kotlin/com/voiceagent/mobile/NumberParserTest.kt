package com.voiceagent.mobile

import com.voiceagent.mobile.parser.EnglishNumberParser
import com.voiceagent.mobile.parser.PolishNumberParser
import org.junit.Assert.assertEquals
import org.junit.Test

class NumberParserTest {
    private val polish = PolishNumberParser()
    private val english = EnglishNumberParser()

    @Test
    fun `polish ordinals and inflected cardinals become digits`() {
        assertEquals("od 12 do 15 lipca", polish.normalize("od dwunastego do piętnastego lipca"))
        assertEquals("dla 2 doroslych osob", polish.normalize("dla dwóch dorosłych osób"))
        assertEquals("na 3 noce", polish.normalize("Na trzy noce"))
        assertEquals("w wieku 5 lat", polish.normalize("w wieku pięciu lat"))
        assertEquals("2 dzieci", polish.normalize("dwoje dzieci"))
    }

    @Test
    fun `polish genitive twelve becomes a digit`() {
        assertEquals("dla 12 osob", polish.normalize("dla dwunastu osob"))
        assertEquals("w wieku 12 lat", polish.normalize("w wieku dwunastu lat"))
    }

    @Test
    fun `polish instrumental collective numerals become digits`() {
        assertEquals("2 doroslych z 2 dzieci", polish.normalize("dwoje doroslych z dwojgiem dzieci"))
    }

    @Test
    fun `numeric date separators survive while spoken compounds still split`() {
        assertEquals("od 12-05-2027 do 15-05-2027", polish.normalize("od 12-05-2027 do 15-05-2027"))
        assertEquals("from 03-04-2027", english.normalize("from 03-04-2027"))
        assertEquals("21 june", english.normalize("twenty-one June"))
    }

    @Test
    fun `english ordinals and unhyphenated cardinals become digits`() {
        assertEquals("from july 12 to july 15", english.normalize("from July twelfth to July fifteenth"))
        assertEquals("2 adults and 1 child", english.normalize("two adults and one child"))
        assertEquals("4 nights", english.normalize("four nights"))
        assertEquals("2 double rooms", english.normalize("two double rooms"))
        assertEquals("21 june", english.normalize("twenty-one June"))
    }

    @Test
    fun `english a hundred compounds become a single number`() {
        assertEquals("100", english.normalize("a hundred"))
        assertEquals("101", english.normalize("a hundred one"))
        assertEquals("121", english.normalize("a hundred twenty-one"))
        assertEquals("121 adults", english.normalize("a hundred twenty-one adults"))
    }
}
