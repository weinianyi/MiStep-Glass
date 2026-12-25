package com.jiusis.mistep;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Bounded LRC timeline, independent of player package or Android UI. */
final class MediaLyrics {
    static final MediaLyrics EMPTY = new MediaLyrics(new long[0], new String[0], "");
    private static final Pattern TIME = Pattern.compile("\\[(?:(\\d{1,3}):)?(\\d{1,4}):(\\d{2})(?:[.,:](\\d{1,3}))?\\]");
    private static final Pattern OFFSET = Pattern.compile("\\[offset:([+-]?\\d{1,9})\\]", Pattern.CASE_INSENSITIVE);
    private static final Pattern WORD_TIME = Pattern.compile("<(?:(?:\\d{1,3}):)?\\d{1,4}:\\d{2}(?:[.,:]\\d{1,3})?>");
    private static final Pattern KRC_LINE = Pattern.compile("^\\[(\\d{1,12}),(\\d{1,12})\\](.*)$");
    private static final Pattern KRC_WORD_TIME = Pattern.compile("<[^>]{1,64}>");
    private final long[] times;
    private final String[] lines;
    private final String plain;
    private MediaLyrics(long[] times, String[] lines, String plain) {
        this.times=times; this.lines=lines; this.plain=plain;
    }
    static boolean isLyricKey(String key) {
        if (key == null) return false;
        String name=key.toLowerCase(Locale.ROOT);
        if (!(name.contains("lyric") || name.equals("lrc") || name.endsWith(".lrc") || name.endsWith("_lrc"))) return false;
        for (String other:new String[]{"url","uri","path","offset","enabled","has_","show_","provider","copyright"})
            if (name.contains(other)) return false;
        return true;
    }
    /** 1000649: a full timed timeline under ANY key name
     *  (unknown publisher keys): LRC/KRC stamps or a
     *  lyricInfo JSON payload that parses to timed lines. */
    static boolean looksLikeTimeline(String text) {
        if (text == null || text.length() < 8) return false;
        String t = text.trim();
        if (!(t.startsWith("[") || t.startsWith("{")
                || t.contains("\n["))) return false;
        MediaLyrics parsed = parse(t);
        return parsed.times.length > 0;
    }
    static boolean isLyricText(String text) {
        if (text == null || text.isEmpty()) return false;
        String lower=text.toLowerCase(Locale.ROOT);
        return !(lower.startsWith("http:") || lower.startsWith("https:") || lower.startsWith("content:")
                || lower.startsWith("file:") || lower.startsWith("/") || lower.equals("true") || lower.equals("false")
                || lower.matches("[+-]?\\d+"));
    }
    private static final class Line {
        long time; String text;
        Line(long time, String text) { this.time=time; this.text=text; }
    }
    static final class Window {
        final String text;
        final int currentLine;
        final int lineCount;
        Window(String text,int currentLine,int lineCount) {
            this.text=text;this.currentLine=currentLine;this.lineCount=lineCount;
        }
    }
    static MediaLyrics parse(String source) {
        if (source == null || source.isEmpty()) return EMPTY;
        String raw=source.substring(0,Math.min(source.length(),262144)).replace("\ufeff", "");
        // 1000648 Kuwo lyrics: Kuwo (and ColorOS-style
        // players) publish official lyrics as a lyricInfo
        // JSON payload in MediaMetadata, e.g.
        // {"songName":..,"lyric":"[00:01]..","rawLyric":..}.
        // The old parser returned EMPTY for any "{" text, so
        // the widget showed no lyrics even when the player
        // provided them. Unwrap the lyric field (player's
        // own lyrics only, no online lookup) and parse it.
        String trimmed=raw.trim();
        if (trimmed.startsWith("{")) {
            String inner=jsonLyricField(trimmed);
            if (inner.isEmpty()) return EMPTY;
            return parse(inner);
        }
        MediaLyrics krc=parseKrc(raw);
        if(krc!=null)return krc;
        long offset=0;
        Matcher adjustment=OFFSET.matcher(raw);
        if (adjustment.find()) offset=Long.parseLong(adjustment.group(1));
        ArrayList<Line> parsed=new ArrayList<>();
        for (String row:raw.split("\\r?\\n",4097)) {
            row=row.trim();
            Matcher tags=TIME.matcher(row);
            ArrayList<Long> stamps=new ArrayList<>();
            int end=0;
            while (tags.find() && tags.start()==end && stamps.size()<8) {
                int seconds=Integer.parseInt(tags.group(3));
                if (seconds>=60) break;
                long hours=tags.group(1)==null?0:Long.parseLong(tags.group(1));
                long minutes=Long.parseLong(tags.group(2));
                String fraction=tags.group(4);
                long ms=fraction==null?0:Integer.parseInt((fraction+"00").substring(0,3));
                stamps.add(Math.max(0,(hours*3600+minutes*60+seconds)*1000+ms+offset));
                end=tags.end();
            }
            String text=limit(WORD_TIME.matcher(row.substring(end)).replaceAll("").trim());
            for (long stamp:stamps) {
                if (parsed.size()>=4096) break;
                parsed.add(new Line(stamp,text));
            }
            if (parsed.size()>=4096) break;
        }
        if (parsed.isEmpty()) {
            String text=raw.trim();
            if (text.startsWith("[") || text.startsWith("{") || text.startsWith("<")) return EMPTY;
            return new MediaLyrics(new long[0],new String[0],limit(text));
        }
        parsed.sort(Comparator.comparingLong(line->line.time));
        ArrayList<Line> unique=new ArrayList<>();
        for (Line line:parsed) {
            if (!unique.isEmpty() && unique.get(unique.size()-1).time==line.time) {
                Line previous=unique.get(unique.size()-1);
                if (!line.text.isEmpty() && !("\n"+previous.text+"\n").contains("\n"+line.text+"\n"))
                    previous.text=limit(previous.text.isEmpty()?line.text:previous.text+"\n"+line.text);
            } else unique.add(line);
        }
        long[] times=new long[unique.size()]; String[] lines=new String[unique.size()];
        for (int i=0;i<times.length;i++) { times[i]=unique.get(i).time; lines[i]=unique.get(i).text; }
        return new MediaLyrics(times,lines,"");
    }
    /** Extract "lyric"/"rawLyric"/"lrc" string from a
     *  lyricInfo JSON payload (bounded, manual unescape --
     *  no JSON library in the pure-JVM selfcheck path). */
    static String jsonLyricField(String json) {
        for (String field : new String[]{"lyric", "rawLyric", "lrc"}) {
            String value=jsonStringField(json, field);
            if (!value.isEmpty()) return value;
        }
        return "";
    }
    static String jsonStringField(String json, String field) {
        String needle="\""+field+"\"";
        int at=json.indexOf(needle);
        if (at<0) return "";
        int colon=json.indexOf(':', at+needle.length());
        if (colon<0) return "";
        int i=colon+1;
        while (i<json.length() && Character.isWhitespace(json.charAt(i))) i++;
        if (i>=json.length() || json.charAt(i)!='"') return "";
        StringBuilder out=new StringBuilder();
        for (i++; i<json.length() && out.length()<262144; i++) {
            char c=json.charAt(i);
            if (c=='"') return out.toString();
            if (c=='\\' && i+1<json.length()) {
                char e=json.charAt(++i);
                switch (e) {
                    case 'n': out.append('\n'); break;
                    case 'r': out.append('\r'); break;
                    case 't': out.append('\t'); break;
                    case 'b': out.append('\b'); break;
                    case 'f': out.append('\f'); break;
                    case 'u':
                        if (i+4<json.length()) {
                            try { out.append((char)Integer.parseInt(
                                    json.substring(i+1,i+5),16)); i+=4; }
                            catch (NumberFormatException bad) { out.append('u'); }
                        } else out.append('u');
                        break;
                    default: out.append(e); break;
                }
            } else out.append(c);
        }
        return "";
    }
    /** 1000650 Kuwo online lyrics (primary source, user
     *  asked why Kuwo was not included): search.kuwo.cn
     *  r.s returns abslist entries with SONGNAME/ARTIST/
     *  DURATION(seconds)/MUSICRID("MUSIC_<rid>"); pick the
     *  best title+artist match, duration diff over 15s
     *  rejected so live/remix versions do not cross-match.
     *  Returns the numeric rid or "". Pure, bounded. */
    static String kuwoPickRid(String searchJson, String title,
            String artist, long durationMs) {
        if (searchJson == null || title == null
                || title.trim().isEmpty()) return "";
        String wantTitle = title.trim().toLowerCase(Locale.ROOT);
        String wantArtist = artist == null ? ""
                : artist.trim().toLowerCase(Locale.ROOT);
        String bestRid = "";
        long bestScore = Long.MIN_VALUE;
        int at = 0;
        while (true) {
            int key = searchJson.indexOf("\"MUSICRID\"", at);
            if (key < 0) break;
            at = key + 10;
            String window = searchJson.substring(
                    Math.max(0, key - 3000),
                    Math.min(searchJson.length(), key + 800));
            String rid = jsonStringField(window, "MUSICRID")
                    .replace("MUSIC_", "").trim();
            if (!rid.matches("[0-9]{1,12}")) continue;
            String name = jsonStringField(window, "SONGNAME")
                    .trim().toLowerCase(Locale.ROOT);
            if (name.isEmpty()) continue;
            long score;
            if (name.equals(wantTitle)) score = 100;
            else if (name.contains(wantTitle)
                    || wantTitle.contains(name)) score = 60;
            else continue;
            String singer = jsonStringField(window, "ARTIST")
                    .trim().toLowerCase(Locale.ROOT);
            if (!wantArtist.isEmpty()) {
                if (singer.equals(wantArtist)) score += 50;
                else if (!singer.isEmpty()
                        && (singer.contains(wantArtist)
                                || wantArtist.contains(singer)))
                    score += 30;
                else score -= 40;
            }
            if (durationMs > 0) {
                String dur = jsonStringField(window, "DURATION");
                try {
                    long diffSec = Math.abs(
                            Long.parseLong(dur.trim())
                                    - durationMs / 1000);
                    if (diffSec > 15) continue;
                    score -= diffSec;
                } catch (NumberFormatException ignored) {}
            }
            if (score > bestScore) {
                bestScore = score;
                bestRid = rid;
            }
        }
        return bestScore < 60 ? "" : bestRid;
    }
    /** 1000650 Kuwo lyric payload: m.kuwo.cn songinfoandlrc
     *  returns data.lrclist[{lineLyric,time(seconds)}];
     *  convert to synced LRC. Empty when no timed lines. */
    static String kuwoLrc(String lyricJson) {
        if (lyricJson == null || lyricJson.isEmpty()) return "";
        StringBuilder out = new StringBuilder();
        int at = 0;
        int lines = 0;
        while (lines < 4096) {
            int key = lyricJson.indexOf("\"lineLyric\"", at);
            if (key < 0) break;
            String chunk = lyricJson.substring(key,
                    Math.min(lyricJson.length(), key + 1200));
            at = key + 11;
            String text = limit(jsonStringField(chunk, "lineLyric")
                    .trim());
            Matcher m = Pattern.compile(
                    "\"time\"\\s*:\\s*\"?([0-9]+(?:\\.[0-9]+)?)")
                    .matcher(chunk);
            if (!m.find()) continue;
            double sec;
            try { sec = Double.parseDouble(m.group(1)); }
            catch (NumberFormatException bad) { continue; }
            if (!(sec >= 0) || sec > 86400) continue;
            long ms = Math.round(sec * 1000);
            out.append('[').append(String.format(Locale.ROOT,
                    "%02d:%02d.%03d", ms / 60000,
                    (ms / 1000) % 60, ms % 1000))
                    .append(']').append(text).append('\n');
            lines++;
        }
        String lrc = out.toString();
        return looksLikeTimeline(lrc) ? lrc : "";
    }
    private static MediaLyrics parseKrc(String raw) {
        ArrayList<Line> parsed=new ArrayList<>();
        for(String row:raw.split("\\r?\\n",4097)) {
            Matcher match=KRC_LINE.matcher(row.trim());
            if(!match.matches())continue;
            long time;
            try {time=Long.parseLong(match.group(1));}catch(NumberFormatException error){continue;}
            String text=limit(KRC_WORD_TIME.matcher(match.group(3)).replaceAll("").trim());
            parsed.add(new Line(Math.max(0,time),text));
            if(parsed.size()>=4096)break;
        }
        if(parsed.isEmpty())return null;
        parsed.sort(Comparator.comparingLong(line->line.time));
        ArrayList<Line> unique=new ArrayList<>();
        for(Line line:parsed) {
            if(!unique.isEmpty()&&unique.get(unique.size()-1).time==line.time) {
                Line previous=unique.get(unique.size()-1);
                if(!line.text.isEmpty()&&!("\n"+previous.text+"\n").contains("\n"+line.text+"\n"))
                    previous.text=limit(previous.text.isEmpty()?line.text:previous.text+"\n"+line.text);
            } else unique.add(line);
        }
        long[] times=new long[unique.size()];String[] lines=new String[unique.size()];
        for(int i=0;i<times.length;i++){times[i]=unique.get(i).time;lines[i]=unique.get(i).text;}
        return new MediaLyrics(times,lines,"");
    }
    static String combineTranslation(String original,String translation) {
        if(original==null||original.isEmpty())return "";
        if(translation==null||translation.isEmpty())return original;
        MediaLyrics source=parse(original),translated=parse(translation);
        if(source.times.length==0||translated.times.length==0)return original+"\n"+translation;
        ArrayList<Line> combined=new ArrayList<>();
        for(int i=0;i<source.times.length;i++)combined.add(new Line(source.times[i],source.lines[i]));
        for(int i=0;i<translated.times.length;i++) {
            String text=translated.lines[i];
            if(text.isEmpty())continue;
            int nearest=-1;
            long distance=Long.MAX_VALUE;
            for(int j=0;j<source.times.length;j++) {
                if(source.lines[j].isEmpty())continue;
                long candidate=Math.abs(source.times[j]-translated.times[i]);
                if(candidate<distance) {distance=candidate;nearest=j;}
            }
            if(nearest<0)combined.add(new Line(translated.times[i],text));
            else {
                String previous=combined.get(nearest).text;
                if(!("\n"+previous+"\n").contains("\n"+text+"\n"))
                    combined.get(nearest).text=limit(previous.isEmpty()?text:previous+"\n"+text);
            }
        }
        combined.sort(Comparator.comparingLong(line->line.time));
        StringBuilder result=new StringBuilder();
        for(Line line:combined) {
            for(String text:line.text.split("\\r?\\n")) {
                if(text.isEmpty())continue;
                long time=Math.max(0,line.time);
                result.append('[').append(String.format(Locale.ROOT,"%02d:%02d.%03d",
                        time/60000,(time/1000)%60,time%1000)).append(']').append(text).append('\n');
            }
        }
        return result.toString();
    }
    private static String limit(String text) {
        int n=Math.min(512,text.length());
        if (n<text.length() && n>0 && Character.isHighSurrogate(text.charAt(n-1))) n--;
        return text.substring(0,n);
    }
    boolean hasLyrics() { return times.length>0 || !plain.isEmpty(); }
    private int index(long position) {
        int low=0,high=times.length;
        while(low<high) {int mid=(low+high)>>>1;if(times[mid]<=position)low=mid+1;else high=mid;}
        return low-1;
    }
    String lineAt(long position) {int at=index(Math.max(0,position));return times.length==0?plain:at<0?"":lines[at];}
    Window windowAt(long position,int maxLines) {
        int wanted=Math.max(1,Math.min(9,maxLines));
        if(times.length==0) {
            if(plain.isEmpty())return new Window("",0,0);
            String[] rows=limit(plain).split("\\r?\\n",wanted+1);
            int count=Math.min(wanted,rows.length);
            return new Window(String.join("\n",java.util.Arrays.copyOf(rows,count)),count==1?0:Math.min(count-1,count/2),count);
        }
        ArrayList<String> visible=new ArrayList<>();
        int at=index(Math.max(0,position));
        int currentVisible=0;
        for(int i=0;i<lines.length&&visible.size()<4096;i++) {
            int first=visible.size();
            for(String row:lines[i].split("\\r?\\n")) {
                if(!row.isEmpty()&&visible.size()<4096)visible.add(row);
            }
            if(i<=at&&visible.size()>first)currentVisible=first;
        }
        if(visible.isEmpty())return new Window("",0,0);
        int count=Math.min(wanted,visible.size());
        int start=Math.max(0,currentVisible-count/2);
        if(start+count>visible.size())start=visible.size()-count;
        StringBuilder text=new StringBuilder();
        for(int i=0;i<count;i++) {
            if(i>0)text.append('\n');
            text.append(visible.get(start+i));
        }
        return new Window(text.toString(),currentVisible-start,count);
    }
    long nextDelay(long position, float speed, boolean playing) {
        if (!playing || !Float.isFinite(speed) || speed<=0 || times.length==0) return -1;
        int next=index(Math.max(0,position))+1;
        if(next>=times.length)return -1;
        return Math.max(16, (long)Math.ceil((times[next]-Math.max(0,position))/(double)speed));
    }
    static long position(long base, long updated, long now, float speed, boolean playing) {
        if (!playing || updated<=0 || !Float.isFinite(speed) || speed<=0) return Math.max(0,base);
        double value=Math.max(0,base)+Math.max(0,now-updated)*(double)speed;
        return (long)Math.max(0,Math.min(Long.MAX_VALUE,value));
    }
}
