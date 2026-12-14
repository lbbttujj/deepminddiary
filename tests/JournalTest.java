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
        System.out.println("Journal tests passed");
    }
}
