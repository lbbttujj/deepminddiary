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
        System.out.println("Journal tests passed");
    }
}
