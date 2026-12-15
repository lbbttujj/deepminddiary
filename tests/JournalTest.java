package diary.local;

import java.time.OffsetDateTime;
import java.util.UUID;

public class JournalTest {
    public static void main(String[] args) throws Exception {
        Journal diary = new Journal();
        String text = "Мой день 🌿\n\"Заметка\"";
        for (int day : new int[]{1, 3, 2}) {
            UUID id = UUID.randomUUID();
            diary.entries.put(id, new Journal.Entry(id,
                    OffsetDateTime.parse("2026-01-0" + day + "T19:11:12+03:00"), text));
        }
        String json = diary.encode();
        Journal copy = new Journal().merge(json).merge(json);
        assert copy.entries.size() == 3;
        assert copy.history().get(0).date.getDayOfMonth() == 3;
        assert copy.history().get(2).text.equals(text);
        for (String invalid : new String[]{json.replace("Заметка", "Конфликт"),
                json + "x", "{}", "{", json.replace("2026-01", "2026-13")}) {
            try {
                copy.merge(invalid);
                throw new AssertionError("Invalid input accepted");
            } catch (Exception expected) {
                assert copy.encode().equals(json);
            }
        }
        UUID middle = copy.history().get(1).id;
        Journal reduced = new Journal().merge(copy.without(middle).encode());
        assert reduced.entries.size() == 2;
        assert !reduced.entries.containsKey(middle);
        assert copy.entries.size() == 3;
        assert reduced.merge(json).entries.size() == 3;
        for (Journal.Entry e : reduced.history()) reduced = reduced.without(e.id);
        assert new Journal().merge(reduced.encode()).entries.isEmpty();
        Journal legacy = Journal.load("{\"version\":1,\"entries\":[]}");
        assert legacy.tags.equals(Journal.fresh().tags) && legacy.tags.size() == 3;
        assert !legacy.tags.add(Journal.normalize(" #Работа "));
        legacy.tags.add(Journal.normalize("Семья"));
        UUID key = UUID.randomUUID();
        legacy.entries.put(key, new Journal.Entry(key, OffsetDateTime.now(), text, legacy.tags));
        Journal tagged = Journal.load(legacy.encode());
        assert tagged.entries.get(key).tags.size() == 4;
        Journal removed = Journal.load(tagged.withoutTag("работа").encode());
        assert removed.entries.get(key).tags.size() == 3;
        assert removed.entries.get(key).text.equals(text);
        assert !removed.tags.contains("работа");
        assert removed.merge(tagged.encode()).entries.get(key).tags.size() == 4;
        for (String name : tagged.tags) removed = removed.withoutTag(name);
        assert Journal.load(removed.encode()).tags.isEmpty();
        assert tagged.without(key).tags.size() == 4;
        Journal search = Journal.fresh();
        java.time.LocalDate day = java.time.LocalDate.of(2026, 3, 5);
        java.util.Set<String> both = new java.util.HashSet<>(java.util.Arrays.asList("цели", "работа"));
        Journal.Entry match = new Journal.Entry(UUID.randomUUID(),
                OffsetDateTime.parse("2026-03-05T00:10:00+05:00"), "План на год завершён", both);
        search.entries.put(match.id, match);
        Journal.Entry other = new Journal.Entry(UUID.randomUUID(), match.date.plusDays(1),
                "План на год", java.util.Collections.singleton("цели"));
        search.entries.put(other.id, other);
        assert search.search("ЗАВЕРШЕН  план", day, both).get(0) == match;
        assert search.search("план", null, both).size() == 1;
        assert search.search("план", day.plusDays(1), both).isEmpty();
        assert search.search("план отсутствует", day, both).isEmpty();
        assert search.search("", day, java.util.Collections.emptySet()).size() == 1;
        assert search.history().get(0) == other;
        Journal edited = Journal.load(search.edit(match.id, "Новый текст", java.util.Collections.singleton("дом")).encode());
        assert edited.entries.size() == search.entries.size();
        assert edited.entries.get(match.id).date.equals(match.date);
        assert edited.entries.get(other.id).text.equals(other.text);
        assert edited.search("новый", day, java.util.Collections.singleton("дом")).size() == 1;
        assert edited.search("план", day, both).isEmpty();
        assert search.entries.get(match.id).text.equals(match.text);
        assert !search.tags.contains("дом");
        try {
            search.edit(match.id, "  ", both);
            throw new AssertionError("Blank edit");
        } catch (IllegalArgumentException expected) {}
        Journal named = search.edit(match.id, match.text, "  Итоги  ", both);
        assert named.search("ИТОГИ план", day, both).size() == 1;
        assert Journal.load(named.encode()).entries.get(match.id).title.equals("Итоги");
        assert named.withoutTag("работа").entries.get(match.id).title.equals("Итоги");
        assert search.merge(named.encode()).entries.get(match.id).title.equals("Итоги");
        Journal renamed = named.edit(match.id, match.text, "Декабрь", both);
        assert renamed.entries.get(match.id).title.equals("Декабрь");
        Journal cleared = renamed.edit(match.id, match.text, "  ", both);
        assert cleared.entries.get(match.id).title.isEmpty();
        assert cleared.entries.get(match.id).date.equals(match.date);
        assert cleared.entries.size() == search.entries.size();
        org.json.JSONObject old = new org.json.JSONObject(search.encode());
        old.getJSONArray("entries").getJSONObject(0).remove("title");
        assert Journal.load(old.toString()).entries.get(match.id).title.isEmpty();
        System.out.println("Journal tests passed");
    }
}
