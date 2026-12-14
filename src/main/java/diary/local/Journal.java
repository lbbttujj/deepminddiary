package diary.local;

import java.time.OffsetDateTime;
import java.util.*;
import org.json.*;

final class Journal {
    static final int LIMIT = 16 * 1024 * 1024;
    final Map<UUID, Entry> entries = new LinkedHashMap<>();

    static final class Entry {
        final UUID id;
        final OffsetDateTime date;
        final String text;

        Entry(UUID id, OffsetDateTime date, String text) {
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
        Journal result = new Journal();
        result.entries.putAll(entries);
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            Entry item = new Entry(UUID.fromString((String)row.get("id")),
                    OffsetDateTime.parse((String)row.get("createdAt")), (String)row.get("text"));
            Entry existing = result.entries.putIfAbsent(item.id, item);
            if (existing != null && (!existing.date.equals(item.date) || !existing.text.equals(item.text)))
                throw new IllegalArgumentException();
        }
        return result;
    }

    Journal without(UUID id) {
        Journal result = new Journal();
        result.entries.putAll(entries);
        if (result.entries.remove(id) == null) throw new IllegalArgumentException();
        return result;
    }

    String encode() throws JSONException {
        JSONArray rows = new JSONArray();
        for (Entry e : entries.values())
            rows.put(new JSONObject().put("id", e.id.toString())
                    .put("createdAt", e.date.toString()).put("text", e.text));
        return new JSONObject().put("version", 1).put("entries", rows).toString(2);
    }

    List<Entry> history() {
        List<Entry> sorted = new ArrayList<>(entries.values());
        sorted.sort(Comparator.comparing((Entry e) -> e.date.toLocalDateTime()).reversed());
        return sorted;
    }
}
