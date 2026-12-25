package com.jiusis.mistep;

import java.text.Normalizer;
import java.util.Locale;

/** Reject another recording before accepting any public-catalog lyric. */
final class MediaLyricMatch {
    static boolean matchesJoined(String joined,long duration,String title,String artist,long candidateDuration) {
        String name=normalized(title),by=normalized(artist);
        if(name.isEmpty()||by.isEmpty()||!normalized(joined).equals(name+by))return false;
        if(duration<=0||candidateDuration<=0)return false;
        long tolerance=Math.max(2000,Math.min(5000,duration/50));
        return Math.abs(duration-candidateDuration)<=tolerance;
    }
    static String normalized(String value) {
        if(value==null)return "";
        return Normalizer.normalize(value,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]","");
    }
    /** 1000651 search variants: strip bracket suffixes
     *  (live/remix/伴奏/feat) and take the first artist, so
     *  catalogues that index the plain title still hit. */
    static String cleanTitle(String title) {
        if (title == null) return "";
        String t = title.replaceAll("[\\(\\[（【][^\\)\\]）】]*[\\)\\]）】]", " ")
                .replaceAll("(?i)\\s*-\\s*(live|remix|伴奏|纯音乐|instrumental|karaoke).*$", "")
                .replaceAll("\\s+", " ").trim();
        return t.isEmpty() ? title.trim() : t;
    }
    static String firstArtist(String artist) {
        if (artist == null) return "";
        String[] parts = artist.split("(?i)(?:[/、,，;；&]|\\s+(?:feat\\.?|featuring|x|×)\\s+)");
        return parts.length == 0 ? artist.trim() : parts[0].trim();
    }
    static boolean versionTag(String text) {
        return text != null && text.toLowerCase(Locale.ROOT).matches(
                ".*(live|remix|伴奏|纯音乐|instrumental|karaoke|dj版|加速|翻唱|cover).*");
    }
    /** 1000651 composite score: title/artist/album/duration,
     *  version tags the original lacks are penalised hard.
     *  Higher is better; <=0 rejects. */
    static int score(String title, String artist, String album, long duration,
            String candTitle, String candArtist, String candAlbum, long candDuration) {
        String name = normalized(cleanTitle(title)), other = normalized(cleanTitle(candTitle));
        if (name.isEmpty() || other.isEmpty()) return -1;
        int score = 0;
        if (name.equals(other)) score += 50;
        else if (other.contains(name) || name.contains(other)) score += 25;
        else return -1;
        String by = normalized(firstArtist(artist)), candBy = normalized(candArtist);
        if (!by.isEmpty() && !candBy.isEmpty()) {
            if (by.equals(candBy)) score += 30;
            else if (candBy.contains(by) || by.contains(candBy)) score += 18;
            else {
                boolean any = false;
                for (String a : artist.split("(?i)(?:[/、,，;；&]|\\s+(?:feat\\.?|featuring|x|×)\\s+)")) {
                    String part = normalized(a);
                    if (part.length() >= 2 && candBy.contains(part)) any = true;
                }
                if (!any) return -1;
                score += 10;
            }
        }
        if (duration > 0 && candDuration > 0) {
            long diff = Math.abs(duration - candDuration);
            long tolerance = Math.max(3000, Math.min(8000, duration / 40));
            if (diff > tolerance) return -1;
            score += (int) Math.max(0, 20 - diff / 500);
        }
        String alb = normalized(album), candAlb = normalized(candAlbum);
        if (!alb.isEmpty() && alb.equals(candAlb)) score += 8;
        if (versionTag(candTitle) && !versionTag(title)) score -= 45;
        if (versionTag(candAlbum) && !versionTag(album)) score -= 15;
        return score;
    }
    static boolean matches(String title,String artist,long duration,String candidateTitle,String candidateArtist,long candidateDuration) {
        String name=normalized(cleanTitle(title));
        if(name.isEmpty()||!name.equals(normalized(cleanTitle(candidateTitle))))return false;
        if(versionTag(candidateTitle)&&!versionTag(title))return false;
        String by=normalized(artist),other=normalized(candidateArtist);
        if(by.isEmpty()||other.isEmpty())return false;
        boolean same=by.equals(other);
        if(!same)for(String a:artist.split("(?i)(?:[/、,，;；&]|\\s+(?:feat\\.?|featuring|x|×)\\s+)"))
            for(String b:candidateArtist.split("(?i)(?:[/、,，;；&]|\\s+(?:feat\\.?|featuring|x|×)\\s+)")) {
                String part=normalized(a);
                if(part.length()>=2&&part.equals(normalized(b)))same=true;
            }
        if(!same)return false;
        // A missing duration cannot distinguish covers, live versions and clipped audio.
        if(duration<=0||candidateDuration<=0)return false;
        long tolerance=Math.max(2000,Math.min(5000,duration/50));
        return Math.abs(duration-candidateDuration)<=tolerance;
    }
}
