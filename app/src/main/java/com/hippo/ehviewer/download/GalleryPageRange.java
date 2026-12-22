package com.hippo.ehviewer.download;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

/** Immutable, zero-based source pages. User input/output is one-based. */
public final class GalleryPageRange {
    private final int[] pages;
    public final int totalPages;

    private GalleryPageRange(int totalPages, int[] pages) {
        this.totalPages = totalPages;
        this.pages = pages;
    }

    /**
     * Reads pages such as "1,2,6-10,25-". Any usual separator, dash or digit form is accepted, as
     * Chinese and Japanese keyboards produce them in place of the ASCII ones.
     */
    public static GalleryPageRange parse(String input, int totalPages) {
        GalleryPageRange result = parse(input, totalPages, false);
        if (result == null) throw new IllegalArgumentException();
        return result;
    }

    /** The valid parts of an input which may still be incomplete, or null if there are none. */
    public static GalleryPageRange parseValidParts(String input, int totalPages) {
        return parse(input, totalPages, true);
    }

    private static GalleryPageRange parse(String input, int totalPages, boolean skipInvalid) {
        if (totalPages <= 0 || input == null) throw new IllegalArgumentException();
        BitSet selected = new BitSet();
        for (String part : normalize(input).split("[,\\s]+")) {
            if (part.isEmpty()) continue;
            try {
                select(selected, part, totalPages);
            } catch (IllegalArgumentException e) {
                if (!skipInvalid) throw e;
            }
        }
        return selected.isEmpty() ? null : new GalleryPageRange(totalPages, selected.stream().toArray());
    }

    /** Throws IllegalArgumentException, of which NumberFormatException is one, for an invalid part. */
    private static void select(BitSet selected, String part, int totalPages) {
        if (!part.matches("[0-9]+|[0-9]+-[0-9]*|-[0-9]+")) throw new IllegalArgumentException();
        int dash = part.indexOf('-');
        int first, last;
        if (dash < 0) first = last = Integer.parseInt(part);
        else {
            first = dash == 0 ? 1 : Integer.parseInt(part.substring(0, dash));
            last = dash == part.length() - 1 ? totalPages : Integer.parseInt(part.substring(dash + 1));
        }
        if (first < 1 || last < first || last > totalPages) throw new IllegalArgumentException();
        selected.set(first - 1, last);
    }

    private static String normalize(String input) {
        StringBuilder result = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (Character.isDigit(c)) result.append(Character.digit(c, 10));
            else if ("，、;；".indexOf(c) >= 0) result.append(',');
            else if ("‐‑‒–—―−－~～〜".indexOf(c) >= 0) result.append('-');
            else result.append(c == '\u3000' ? ' ' : c);
        }
        // "6 - 10" is one range, although spaces also separate pages.
        return result.toString().replaceAll("(?<=[0-9])\\s*-\\s*(?=[0-9])", "-");
    }

    /** A range of zero-based pages, of which there must be at least one. */
    public static GalleryPageRange of(BitSet pages, int totalPages) {
        if (pages.isEmpty() || pages.length() > totalPages) throw new IllegalArgumentException();
        return new GalleryPageRange(totalPages, pages.stream().toArray());
    }

    public static GalleryPageRange all(int totalPages) { return parse("1-", totalPages); }

    /** Pages of either range. A null range adds nothing. */
    public GalleryPageRange union(GalleryPageRange other) {
        if (other == null) return this;
        BitSet selected = bits();
        selected.or(other.bits());
        return new GalleryPageRange(Math.max(totalPages, other.totalPages), selected.stream().toArray());
    }

    /** Number of pages in this range which the other one lacks. A null range lacks all of them. */
    public int countMissingFrom(GalleryPageRange other) {
        if (other == null) return pages.length;
        BitSet missing = bits();
        missing.andNot(other.bits());
        return missing.cardinality();
    }

    /** What an edit of a range does to a page. */
    public enum Change { KEPT, ADDED, REMOVED }

    /** Contiguous pages which an edit changes alike. */
    public record Part(int first, int last, Change change) {
        @Override public String toString() { return label(first, last); }
    }

    /** Pages "first" to "last", both zero-based, as they are entered. */
    public static String label(int first, int last) {
        return first == last ? "" + (first + 1) : (first + 1) + "-" + (last + 1);
    }

    /** The pages of either range in order, split wherever the edit changes them differently. A null range is empty. */
    public static List<Part> changes(GalleryPageRange from, GalleryPageRange to) {
        BitSet before = from != null ? from.bits() : new BitSet(), after = to != null ? to.bits() : new BitSet();
        BitSet either = (BitSet) before.clone();
        either.or(after);
        List<Part> result = new ArrayList<>();
        for (int first = either.nextSetBit(0), next; first >= 0; first = either.nextSetBit(next)) {
            boolean old = before.get(first), kept = after.get(first);
            next = first + 1;
            while (either.get(next) && before.get(next) == old && after.get(next) == kept) next++;
            result.add(new Part(first, next - 1, !old ? Change.ADDED : kept ? Change.KEPT : Change.REMOVED));
        }
        return result;
    }

    /** A range of every page is an ordinary full download. */
    public boolean isFull() { return pages.length == totalPages; }

    private BitSet bits() {
        BitSet result = new BitSet(totalPages);
        for (int page : pages) result.set(page);
        return result;
    }

    public boolean contains(int page) { return Arrays.binarySearch(pages, page) >= 0; }
    public int size() { return pages.length; }
    public int[] pages() { return pages.clone(); }
    @Override public String toString() {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < pages.length; i++) {
            int first = pages[i], last = first;
            while (i + 1 < pages.length && pages[i + 1] == last + 1) last = pages[++i];
            if (result.length() > 0) result.append(',');
            result.append(first + 1);
            if (last != first) result.append('-').append(last + 1);
        }
        return result.toString();
    }

    /** Page numbers for a list entry, which has no room for many separate parts. */
    public String toShortString() {
        String[] parts = toString().split(",");
        return parts.length <= 2 ? String.join(",", parts) : parts[0] + "," + parts[1] + ",…";
    }

    public static int positionForSourcePage(int page, int[] available) {
        if (available.length == 0) return -1;
        int found = Arrays.binarySearch(available, page);
        if (found >= 0) return found;
        int next = -found - 1;
        if (next < available.length && available[next] == page + 1) return next;
        return Math.max(0, next - 1);
    }
}
