package diary.local;

import java.time.OffsetDateTime;
import java.util.*;
import org.json.*;

final class Journal {
    static final int LIMIT = 16 * 1024 * 1024;
    final Map<UUID, Entry> entries = new LinkedHashMap<>();

    final Set<String> tags = new LinkedHashSet<>();

    static Journal fresh() {
        Journal diary = new Journal();
        diary.tags.addAll(Arrays.asList("психология", "цели", "работа"));
        return diary;
    }

    static Journal load(String json) throws JSONException {
        return (new JSONObject(json).has("tags") ? new Journal() : fresh()).merge(json);
    }

    Journal copy() {
        Journal result = new Journal();
        result.tags.addAll(tags);
        result.entries.putAll(entries);
        return result;
    }

    static String normalize(String value) {
        String tag = value.trim().replaceFirst("^#+", "").trim()
                .replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        if (tag.isEmpty() || tag.length() > 40) throw new IllegalArgumentException();
        return tag;
    }

    Journal withoutTag(String tag) {
        Journal next = copy();
        next.tags.remove(tag);
        for (Entry entry : entries.values()) {
            if (!entry.tags.contains(tag)) continue;
            Set<String> remaining = new LinkedHashSet<>(entry.tags);
            remaining.remove(tag);
            next.entries.put(entry.id, new Entry(entry.id, entry.date, entry.text, entry.title, remaining));
        }
        return next;
    }

    private static Set<String> readTags(JSONObject object) throws JSONException {
        Set<String> names = new LinkedHashSet<>();
        if (object.has("tags")) {
            JSONArray array = object.getJSONArray("tags");
            for (int i = 0; i < array.length(); i++) names.add(normalize((String)array.get(i)));
        }
        return names;
    }

    static final class Entry {
        final UUID id;
        final OffsetDateTime date;
        final String text;
        final String title;

        final Set<String> tags;

        Entry(UUID id, OffsetDateTime date, String text) {
            this(id, date, text, Collections.emptySet());
        }

        Entry(UUID id, OffsetDateTime date, String text, Set<String> tags) {
            this(id, date, text, "", tags);
        }

        Entry(UUID id, OffsetDateTime date, String text, String title, Set<String> tags) {
            this.tags = Collections.unmodifiableSet(new LinkedHashSet<>(tags));
            this.title = title.trim();
            if (text.trim().isEmpty()) throw new IllegalArgumentException();
            this.id = id;
            this.date = date;
            this.text = text;
        }
    }

    Journal merge(String json) throws JSONException {
        JSONTokener input = new JSONTokener(json);
        JSONObject root = new JSONObject(input);
        if (input.nextClean() != 0 || !Integer.valueOf(1).equals(root.get("version")))
            throw new IllegalArgumentException();
        JSONArray rows = root.getJSONArray("entries");
        Journal result = copy();
        result.tags.addAll(readTags(root));
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            Entry item = new Entry(UUID.fromString((String)row.get("id")),
                    OffsetDateTime.parse((String)row.get("createdAt")), (String)row.get("text"),
                    row.has("title") ? (String)row.get("title") : "", readTags(row));
            result.tags.addAll(item.tags);
            Entry existing = result.entries.putIfAbsent(item.id, item);
            if (existing != null && (!existing.date.equals(item.date) || !existing.text.equals(item.text)))
                throw new IllegalArgumentException();
            if (existing != null && !existing.title.isEmpty() && !item.title.isEmpty()
                    && !existing.title.equals(item.title)) throw new IllegalArgumentException();
            if (existing != null && (!existing.tags.containsAll(item.tags)
                    || (existing.title.isEmpty() && !item.title.isEmpty()))) {
                Set<String> combined = new LinkedHashSet<>(existing.tags);
                combined.addAll(item.tags);
                result.entries.put(item.id, new Entry(item.id, item.date, item.text,
                        existing.title.isEmpty() ? item.title : existing.title, combined));
            }
        }
        return result;
    }

    Journal edit(UUID id, String text, Set<String> names) {
        return edit(id, text, entries.get(id).title, names);
    }

    Journal edit(UUID id, String text, String title, Set<String> names) {
        Entry original = Objects.requireNonNull(entries.get(id));
        Journal next = copy();
        next.tags.addAll(names);
        next.entries.put(id, new Entry(id, original.date, text, title, names));
        return next;
    }

    Journal without(UUID id) {
        Journal result = copy();
        if (result.entries.remove(id) == null) throw new IllegalArgumentException();
        return result;
    }

    String encode() throws JSONException {
        JSONArray rows = new JSONArray();
        for (Entry e : entries.values())
            rows.put(new JSONObject().put("id", e.id.toString())
                    .put("createdAt", e.date.toString()).put("text", e.text).put("title", e.title)
                    .put("tags", new JSONArray(e.tags)));
        return new JSONObject().put("version", 1).put("tags", new JSONArray(tags)).put("entries", rows).toString(2);
    }

    private static String fold(String text) {
        return text.toLowerCase(Locale.ROOT).replace('ё', 'е');
    }

    List<Entry> search(String query, java.time.LocalDate day, Set<String> filters) {
        String[] words = fold(query.trim()).split("\\s+");
        List<Entry> matches = new ArrayList<>();
        outer: for (Entry entry : entries.values()) {
            if (day != null && !day.equals(entry.date.toLocalDate())) continue;
            if (!entry.tags.containsAll(filters)) continue;
            if (!words[0].isEmpty()) {
                String text = fold(entry.title + " " + entry.text);
                for (String word : words) if (!text.contains(word)) continue outer;
            }
            matches.add(entry);
        }
        matches.sort(Comparator.comparing((Entry e) -> e.date.toLocalDateTime()).reversed());
        return matches;
    }

    List<Entry> history() {
        return search("", null, Collections.emptySet());
    }
}
