package com.shijie.tv;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class HlsAdFilter {
    private static final Pattern NUMBERED_SEGMENT = Pattern.compile(
            "^(.*\\D)(\\d+)\\.([A-Za-z0-9]{1,5})(?:\\?.*)?$");
    private static final int MIN_CONFIDENCE_SEGMENTS = 20;
    private static final int MAX_AD_SEGMENTS_PER_BREAK = 30;
    private static final long MAX_AD_BREAK_DURATION_MS = 120000L;

    private HlsAdFilter() { }

    static Result filter(String playlist) {
        if (playlist == null || !playlist.startsWith("#EXTM3U") || !playlist.contains("#EXTINF:")) {
            return new Result(playlist == null ? "" : playlist, 0, 0L);
        }

        String[] lines = playlist.split("\\r?\\n", -1);
        List<Group> groups = parseGroups(lines);
        Map<String, SignatureStats> signatures = collectSignatures(groups);
        SignatureStats dominant = dominantSignature(signatures);
        if (dominant == null || dominant.total < MIN_CONFIDENCE_SEGMENTS
                || dominant.dominantCount * 100 < dominant.total * 80) {
            return new Result(playlist, 0, 0L);
        }

        boolean[] remove = new boolean[lines.length];
        int removedSegments = 0;
        long removedDurationMs = 0L;
        for (int i = 0; i < groups.size(); i++) {
            Group group = groups.get(i);
            if (!isAdBreak(groups, i, dominant)) continue;
            for (int line = group.startLine; line < group.endLine; line++) remove[line] = true;
            removedSegments += group.segments.size();
            removedDurationMs += group.durationMs;
        }
        if (removedSegments == 0) return new Result(playlist, 0, 0L);

        StringBuilder filtered = new StringBuilder(playlist.length());
        boolean lastMeaningfulWasDiscontinuity = false;
        for (int i = 0; i < lines.length; i++) {
            if (remove[i]) continue;
            String line = lines[i];
            boolean discontinuity = "#EXT-X-DISCONTINUITY".equals(line.trim());
            if (discontinuity && lastMeaningfulWasDiscontinuity) continue;
            filtered.append(line);
            if (i < lines.length - 1) filtered.append('\n');
            if (line.trim().length() > 0) lastMeaningfulWasDiscontinuity = discontinuity;
        }
        return new Result(filtered.toString(), removedSegments, removedDurationMs);
    }

    private static List<Group> parseGroups(String[] lines) {
        ArrayList<Group> groups = new ArrayList<Group>();
        Group current = new Group(0, lines.length);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if ("#EXT-X-DISCONTINUITY".equals(line)) {
                current.endLine = i;
                groups.add(current);
                current = new Group(i + 1, lines.length);
                continue;
            }
            if (!line.startsWith("#EXTINF:")) continue;
            int uriLine = nextUriLine(lines, i + 1);
            if (uriLine < 0) continue;
            Segment segment = parseSegment(lines[uriLine].trim(), durationMs(line));
            if (segment != null) {
                current.segments.add(segment);
                current.durationMs += segment.durationMs;
            }
            i = uriLine;
        }
        groups.add(current);
        return groups;
    }

    private static int nextUriLine(String[] lines, int start) {
        for (int i = start; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.length() == 0 || line.startsWith("#")) continue;
            return i;
        }
        return -1;
    }

    private static long durationMs(String extInf) {
        int colon = extInf.indexOf(':');
        int comma = extInf.indexOf(',', colon + 1);
        String value = comma < 0 ? extInf.substring(colon + 1) : extInf.substring(colon + 1, comma);
        try { return Math.round(Double.parseDouble(value.trim()) * 1000d); }
        catch (Exception ignored) { return 0L; }
    }

    private static Segment parseSegment(String uri, long durationMs) {
        int slash = Math.max(uri.lastIndexOf('/'), uri.lastIndexOf('\\'));
        String filename = slash >= 0 ? uri.substring(slash + 1) : uri;
        Matcher matcher = NUMBERED_SEGMENT.matcher(filename);
        if (!matcher.matches()) return null;
        String key = matcher.group(1) + "." + matcher.group(3).toLowerCase(Locale.US);
        return new Segment(key, matcher.group(2).length(), durationMs);
    }

    private static Map<String, SignatureStats> collectSignatures(List<Group> groups) {
        HashMap<String, SignatureStats> result = new HashMap<String, SignatureStats>();
        for (Group group : groups) for (Segment segment : group.segments) {
            SignatureStats stats = result.get(segment.key);
            if (stats == null) {
                stats = new SignatureStats(segment.key);
                result.put(segment.key, stats);
            }
            stats.add(segment.digitLength);
        }
        return result;
    }

    private static SignatureStats dominantSignature(Map<String, SignatureStats> signatures) {
        SignatureStats result = null;
        for (SignatureStats candidate : signatures.values()) {
            candidate.finish();
            if (result == null || candidate.total > result.total) result = candidate;
        }
        return result;
    }

    private static boolean isAdBreak(List<Group> groups, int index, SignatureStats dominant) {
        Group group = groups.get(index);
        if (group.segments.size() < 2 || group.segments.size() > MAX_AD_SEGMENTS_PER_BREAK
                || group.durationMs <= 0L || group.durationMs > MAX_AD_BREAK_DURATION_MS) return false;
        for (Segment segment : group.segments) {
            if (!dominant.key.equals(segment.key) || segment.digitLength == dominant.dominantLength) return false;
        }
        return hasDominantSegments(groups, index, -1, dominant)
                && hasDominantSegments(groups, index, 1, dominant);
    }

    private static boolean hasDominantSegments(List<Group> groups, int index, int direction,
                                                SignatureStats dominant) {
        for (int i = index + direction; i >= 0 && i < groups.size(); i += direction) {
            if (groups.get(i).segments.isEmpty()) continue;
            for (Segment segment : groups.get(i).segments) {
                if (dominant.key.equals(segment.key)
                        && segment.digitLength == dominant.dominantLength) return true;
            }
            return false;
        }
        return false;
    }

    static final class Result {
        final String playlist;
        final int removedSegments;
        final long removedDurationMs;

        Result(String playlist, int removedSegments, long removedDurationMs) {
            this.playlist = playlist;
            this.removedSegments = removedSegments;
            this.removedDurationMs = removedDurationMs;
        }
    }

    private static final class Group {
        final int startLine;
        int endLine;
        long durationMs;
        final List<Segment> segments = new ArrayList<Segment>();

        Group(int startLine, int endLine) {
            this.startLine = startLine;
            this.endLine = endLine;
        }
    }

    private static final class Segment {
        final String key;
        final int digitLength;
        final long durationMs;

        Segment(String key, int digitLength, long durationMs) {
            this.key = key;
            this.digitLength = digitLength;
            this.durationMs = durationMs;
        }
    }

    private static final class SignatureStats {
        final String key;
        final Map<Integer, Integer> counts = new HashMap<Integer, Integer>();
        int total;
        int dominantLength;
        int dominantCount;

        SignatureStats(String key) { this.key = key; }

        void add(int length) {
            Integer count = counts.get(length);
            counts.put(length, count == null ? 1 : count + 1);
            total++;
        }

        void finish() {
            for (Map.Entry<Integer, Integer> entry : counts.entrySet()) {
                if (entry.getValue() > dominantCount) {
                    dominantLength = entry.getKey();
                    dominantCount = entry.getValue();
                }
            }
        }
    }
}
