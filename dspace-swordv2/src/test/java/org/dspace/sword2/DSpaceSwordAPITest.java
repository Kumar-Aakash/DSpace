/**
 * The contents of this file are subject to the license and copyright
 * detailed in the LICENSE and NOTICE files at the root of the source
 * tree and available online at
 *
 * http://www.dspace.org/license/
 */
package org.dspace.sword2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.Test;

/**
 * Unit tests for {@link DSpaceSwordAPI#analyseAccept(String)}.
 * The parser is package-private and static so these tests do not construct
 * {@link DSpaceSwordAPI}, whose field initializers start the content services.
 */
public class DSpaceSwordAPITest {

    /**
     * Chrome sends application/signed-exchange;v=b3;q=0.7. The unfixed parser
     * reads v=b3 as a quality value and throws NumberFormatException.
     */
    @Test
    public void chromeSignedExchangeDoesNotThrowAndKeepsQuality() {
        TreeMap<Float, List<String>> analysed = analyse(
            "text/html,application/xhtml+xml,application/xml;q=0.9,"
                + "image/avif,image/webp,image/apng,*/*;q=0.8,"
                + "application/signed-exchange;v=b3;q=0.7");

        assertEquals(List.of("application/signed-exchange;v=b3"), analysed.get(0.7f));
        assertEquals(List.of("application/xml"), analysed.get(0.9f));
        assertEquals(List.of("*/*"), analysed.get(0.8f));
        assertTrue(qualityOf(analysed, "text/html") > 0.9f);
    }

    /**
     * SWORD clients ask for application/atom+xml;type=entry and type=feed.
     * A q parameter after type= used to be parsed from the type parameter.
     */
    @Test
    public void swordTypeParameterWithQuality() {
        TreeMap<Float, List<String>> entry = analyse(
            "application/atom+xml;type=entry;q=1.0");
        TreeMap<Float, List<String>> feed = analyse(
            "application/atom+xml;type=feed;q=0.9");

        assertEquals(List.of("application/atom+xml;type=entry"), entry.get(1.0f));
        assertEquals(List.of("application/atom+xml;type=feed"), feed.get(0.9f));
    }

    /**
     * {@code v=1} is a number after two characters, so the old parser stored
     * quality 1 and ignored {@code q=0.5}. It did not throw. Disseminators are
     * chosen from the lowest key, so using 0.5 would try this type first.
     */
    @Test
    public void numericParameterTailKeepsLegacyQuality() {
        TreeMap<Float, List<String>> analysed = analyse(
            "application/rdf+xml;q=0.6,application/atom+xml;v=1;q=0.5");

        assertEquals(List.of("application/rdf+xml"), analysed.get(0.6f));
        assertEquals(List.of("application/atom+xml;v=1"), analysed.get(1.0f));
        List<Float> keys = new ArrayList<>(analysed.keySet());
        assertEquals(List.of(0.6f, 1.0f), keys);
    }

    @Test
    public void negativeQualityUsesTheHistoricalFormula() {
        TreeMap<Float, List<String>> analysed = analyse("application/xml;q=-1");

        assertEquals(List.of("application/xml"), analysed.get(1.0f));
    }

    @Test
    public void nanQualityDoesNotThrow() {
        TreeMap<Float, List<String>> analysed = analyse("application/xml;q=NaN");

        assertEquals(1, analysed.size());
        assertTrue(Float.isNaN(analysed.firstKey()));
        assertEquals(List.of("application/xml"), analysed.firstEntry().getValue());
    }

    @Test
    public void infiniteQualityIsStoredAsExplicit() {
        TreeMap<Float, List<String>> analysed = analyse("application/xml;q=Infinity");

        assertEquals(Float.valueOf(Float.POSITIVE_INFINITY), analysed.firstKey());
        assertEquals(List.of("application/xml"), analysed.firstEntry().getValue());
    }

    @Test
    public void nullHeaderReturnsNull() {
        assertNull(DSpaceSwordAPI.analyseAcceptHeader(null));
    }

    @Test
    public void starRangeWithoutQualityIsKept() {
        TreeMap<Float, List<String>> analysed = analyse("*/*");

        assertEquals(List.of("*/*"), analysed.firstEntry().getValue());
        assertEquals(1, analysed.size());
    }

    @Test
    public void multipleExplicitQualitiesStayInAscendingKeyOrder() {
        TreeMap<Float, List<String>> analysed = analyse(
            "text/html;q=0.5,application/xml;q=0.9,*/*;q=0.1");

        List<Float> keys = new ArrayList<>(analysed.keySet());
        assertEquals(List.of(0.1f, 0.5f, 0.9f), keys);
        assertEquals(List.of("*/*"), analysed.get(0.1f));
        assertEquals(List.of("text/html"), analysed.get(0.5f));
        assertEquals(List.of("application/xml"), analysed.get(0.9f));
    }

    /**
     * Ranges with no q stay in listed order, above the highest explicit q.
     * SwordDisseminatorFactory walks this map from the lowest key, so the
     * order is part of the negotiation contract.
     */
    @Test
    public void missingQualityKeepsHistoricalRelativeOrder() {
        TreeMap<Float, List<String>> analysed = analyse(
            "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");

        List<String> inOrder = new ArrayList<>();
        for (Map.Entry<Float, List<String>> entry : analysed.entrySet()) {
            inOrder.addAll(entry.getValue());
        }
        assertEquals(
            List.of("*/*", "application/xml", "text/html", "application/xhtml+xml"),
            inOrder);
        assertTrue(qualityOf(analysed, "text/html") > 0.9f);
        assertTrue(qualityOf(analysed, "text/html") <= 1.0f);
        assertTrue(qualityOf(analysed, "application/xhtml+xml")
                       > qualityOf(analysed, "text/html"));
    }

    @Test
    public void qualityOfOneIsExplicit() {
        TreeMap<Float, List<String>> analysed = analyse(
            "text/html,application/atom+xml;q=1.0");

        assertEquals(
            List.of("text/html", "application/atom+xml"),
            analysed.get(1.0f));
    }

    @Test
    public void qualityOfOneWithoutFraction() {
        TreeMap<Float, List<String>> analysed = analyse("application/xml;q=1");

        assertEquals(List.of("application/xml"), analysed.get(1.0f));
    }

    /**
     * q=0 is still folded into the unspecified band. RFC 9110 says q=0 is not
     * acceptable. Changing that would reorder negotiation, so it stays.
     */
    @Test
    public void explicitZeroQualityKeepsHistoricalPlacement() {
        TreeMap<Float, List<String>> alone = analyse("text/plain;q=0,application/xml");
        assertEquals(List.of("text/plain"), alone.get(0f));
        assertTrue(qualityOf(alone, "application/xml") > 0f);

        TreeMap<Float, List<String>> withHigher = analyse(
            "text/plain;q=0,application/xml;q=0.5");
        assertEquals(
            List.of("text/plain", "application/xml"),
            withHigher.get(0.5f));
    }

    @Test
    public void equalQualitiesStayInHeaderOrder() {
        TreeMap<Float, List<String>> analysed = analyse(
            "application/atom+xml;q=0.5,application/rdf+xml;q=0.5");

        assertEquals(
            List.of("application/atom+xml", "application/rdf+xml"),
            analysed.get(0.5f));
    }

    @Test
    public void whitespaceAroundQualityIsIgnored() {
        TreeMap<Float, List<String>> analysed = analyse(
            " application/xml ; q=0.9 , application/signed-exchange; v=b3; q=0.7 ");

        assertEquals(List.of("application/xml"), analysed.get(0.9f));
        assertEquals(List.of("application/signed-exchange;v=b3"), analysed.get(0.7f));
    }

    /**
     * A quality token in the second position already parsed. The following
     * parameter must stay where the historical code put the q token, because
     * that request did not throw.
     */
    @Test
    public void qualityBeforeAnotherParameterKeepsHistoricalTypeString() {
        TreeMap<Float, List<String>> analysed = analyse(
            "application/atom+xml;q=0.7;type=entry");

        assertEquals(List.of("application/atom+xml;q=0.7"), analysed.get(0.7f));
    }

    /**
     * Four or more components used to ignore every parameter and not throw.
     * Plugin names are matched on that bare type, so the string must stay bare.
     */
    @Test
    public void fourComponentsKeepBareTypeAndPositionalQuality() {
        TreeMap<Float, List<String>> analysed = analyse(
            "application/atom+xml;type=feed;charset=utf-8;q=0.2");

        assertEquals(1, analysed.size());
        assertEquals(List.of("application/atom+xml"), analysed.firstEntry().getValue());
        assertTrue(analysed.firstKey() > 0.2f);
    }

    @Test
    public void singleMediaParameterWithoutQualityIsKept() {
        TreeMap<Float, List<String>> analysed = analyse(
            "application/atom+xml;type=entry");

        assertEquals(List.of("application/atom+xml;type=entry"),
                     analysed.firstEntry().getValue());
    }

    @Test
    public void malformedQualityDoesNotThrow() {
        TreeMap<Float, List<String>> analysed = analyse(
            "application/atom+xml;q=nope,application/xml;q=0.4");

        assertEquals(List.of("application/xml"), analysed.get(0.4f));
        assertTrue(qualityOf(analysed, "application/atom+xml") > 0.4f);
    }

    @Test
    public void malformedQualityBeforeAnotherParameterStaysBare() {
        TreeMap<Float, List<String>> analysed = analyse(
            "application/atom+xml;q=nope;type=entry");

        assertEquals(1, analysed.size());
        assertEquals(List.of("application/atom+xml"), analysed.firstEntry().getValue());
    }

    @Test
    public void twoMediaParametersWithoutQualityKeepTheFirst() {
        TreeMap<Float, List<String>> analysed = analyse(
            "application/atom+xml;type=entry;charset=utf-8");

        assertEquals(List.of("application/atom+xml;type=entry"),
                     analysed.firstEntry().getValue());
    }

    @Test
    public void malformedQualityAfterMediaParameterDoesNotThrow() {
        TreeMap<Float, List<String>> analysed = analyse(
            "application/signed-exchange;v=b3;q=nope");

        assertEquals(1, analysed.size());
        assertEquals(List.of("application/signed-exchange;v=b3"),
                     analysed.firstEntry().getValue());
    }

    /**
     * The length-2 path matches the parameter name "q=" exactly. An upper-case
     * Q is still a media parameter, as it has been since this method was added.
     */
    @Test
    public void upperCaseQualityNameStaysAMediaParameter() {
        TreeMap<Float, List<String>> analysed = analyse("application/xml;Q=0.9");

        assertEquals(List.of("application/xml;Q=0.9"), analysed.firstEntry().getValue());
        assertTrue(!Float.valueOf(0.9f).equals(analysed.firstKey()));
    }

    /**
     * A 1-character parameter used to throw StringIndexOutOfBoundsException
     * from substring(2). A 2-character parameter produced an empty slice and
     * NumberFormatException. Neither was caught, so the edit request was a 500.
     * The real q value is used and the short parameter stays on the type.
     */
    @Test
    public void shortFirstParameterDoesNotThrow() {
        TreeMap<Float, List<String>> oneChar = analyse("application/xml;v;q=0.5");
        TreeMap<Float, List<String>> twoChar = analyse("application/xml;ab;q=0.5");
        TreeMap<Float, List<String>> equalsOnly = analyse("application/xml;=;q=0.5");

        assertEquals(List.of("application/xml;v"), oneChar.get(0.5f));
        assertEquals(List.of("application/xml;ab"), twoChar.get(0.5f));
        assertEquals(List.of("application/xml;="), equalsOnly.get(0.5f));
    }

    @Test
    public void blankParameterBeforeQualityIsNotAttached() {
        TreeMap<Float, List<String>> analysed = analyse("application/xml;;q=0.8");

        assertEquals(List.of("application/xml"), analysed.get(0.8f));
    }

    @Test
    public void emptyHeaderDoesNotThrow() {
        TreeMap<Float, List<String>> analysed = analyse("");

        assertEquals(1, analysed.size());
    }

    private TreeMap<Float, List<String>> analyse(String header) {
        return DSpaceSwordAPI.analyseAcceptHeader(header);
    }

    private float qualityOf(TreeMap<Float, List<String>> analysed, String mediaType) {
        for (Map.Entry<Float, List<String>> entry : analysed.entrySet()) {
            if (entry.getValue().contains(mediaType)) {
                return entry.getKey();
            }
        }
        throw new AssertionError("Media type not found: " + mediaType);
    }
}
