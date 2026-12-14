package diary.local;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.Bundle;
import android.text.*;
import android.util.AtomicFile;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;

public class MainActivity extends Activity {
    private static final int INK = 0xff191919, MUTED = 0xff686868, SOFT = 0xfff5f5f5;
    private static final int EXPORT = 1, IMPORT = 2;
    private static final Locale RU = new Locale("ru");
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private LinearLayout root, compose, history, top, tabs, reader, card;
    private TextView expand, delete;
    private UUID reading;
    private boolean expanded;
    private TextView writeTab, historyTab, save, tagButton, today;
    private final Set<String> selected = new LinkedHashSet<>();
    private EditText editor;
    private Journal journal;
    private AtomicFile file;
    private boolean busy, showingHistory;
    private SharedPreferences drafts;

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    private LinearLayout box(boolean vertical) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private GradientDrawable pill(int color, int radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        return bg;
    }

    private TextView label(String s, int size, int color, boolean medium) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER_VERTICAL);
        if (medium) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    private TextView action(String title, Runnable click) {
        TextView v = label(title, 15, INK, true);
        v.setGravity(Gravity.CENTER);
        v.setMinHeight(dp(48));
        v.setPadding(dp(16), 0, dp(16), 0);
        v.setOnClickListener(view -> click.run());
        return v;
    }

    private void fill(LinearLayout parent, View v) {
        boolean vertical = parent.getOrientation() == LinearLayout.VERTICAL;
        parent.addView(v, new LinearLayout.LayoutParams(vertical ? -1 : 0, vertical ? 0 : -1, 1));
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(Color.WHITE);
        getWindow().setNavigationBarColor(Color.WHITE);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        drafts = getSharedPreferences("draft", MODE_PRIVATE);
        file = new AtomicFile(new File(getFilesDir(), "diary.json"));
        root = box(true);
        root.setBackgroundColor(Color.WHITE);
        root.setPadding(dp(18), dp(6), dp(18), dp(14));
        setContentView(root);

        top = box(false);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.book);
        top.addView(logo, dp(30), dp(30));
        TextView title = label("Дневник", 21, INK, true);
        title.setPadding(dp(10), 0, 0, 0);
        fill(top, title);
        TextView menu = action("•••", this::menu);
        menu.setContentDescription("Теги, экспорт и импорт");
        menu.setBackground(pill(SOFT, 28));
        top.addView(menu, dp(54), dp(48));
        root.addView(top, -1, dp(60));

        tabs = box(false);
        tabs.setBackground(pill(SOFT, 30));
        tabs.setPadding(dp(4), dp(4), dp(4), dp(4));
        writeTab = action("Запись", () -> select(false));
        historyTab = action("История", () -> select(true));
        fill(tabs, writeTab);
        fill(tabs, historyTab);
        root.addView(tabs, -1, dp(56));

        compose = box(true);
        today = label("", 17, INK, true);
        LinearLayout heading = box(false);
        fill(heading, today);
        expand = action("Развернуть", () -> expandEditor(!expanded));
        heading.addView(expand);
        compose.addView(heading, -1, dp(56));
        card = box(true);
        card.setBackground(pill(SOFT, 26));
        card.setPadding(dp(16), dp(12), dp(12), dp(12));
        editor = new EditText(this);
        editor.setBackground(null);
        editor.setTextSize(18);
        editor.setTextColor(INK);
        editor.setHintTextColor(MUTED);
        editor.setHint("Чем хочется поделиться?");
        editor.setGravity(Gravity.TOP | Gravity.START);
        editor.setLineSpacing(dp(4), 1);
        editor.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        editor.setText(drafts.getString("text", ""));
        editor.setSelection(editor.length());
        fill(card, editor);
        LinearLayout foot = box(false);
        selected.addAll(drafts.getStringSet("tags", Collections.emptySet()));
        tagButton = action("# Теги", () -> chooseTags(null));
        tagButton.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        tagButton.setPadding(dp(4), 0, dp(8), 0);
        tagButton.setSingleLine();
        tagButton.setEllipsize(TextUtils.TruncateAt.END);
        fill(foot, tagButton);
        save = action("Сохранить  ↑", this::save);
        save.setTextColor(Color.WHITE);
        save.setBackground(pill(INK, 26));
        foot.addView(save);
        card.addView(foot, -1, dp(50));
        fill(compose, card);
        fill(root, compose);
        history = box(true);
        fill(root, history);
        reader = box(true);
        reader.setVisibility(View.GONE);
        fill(root, reader);
        editor.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        editor.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int start,int n,int after) {}
            public void onTextChanged(CharSequence s,int start,int before,int n) {}
            public void afterTextChanged(Editable s) { update(); }
        });
        select(state != null && state.getBoolean("history"));
        if (state != null && !showingHistory) {
            expandEditor(state.getBoolean("expanded"));
            int start = state.getInt("start", editor.length());
            int end = state.getInt("end", editor.length());
            if (start >= 0 && end >= 0 && Math.max(start, end) <= editor.length())
                editor.setSelection(start, end);
        }
        task(() -> {
            try { return Journal.load(read(file.openRead())); }
            catch (FileNotFoundException e) {
                if (file.getBaseFile().exists()) throw e;
                return Journal.fresh();
            }
        }, result -> {
            journal = result;
            if (showingHistory) {
                render();
                if (state != null && state.containsKey("reading")) {
                    Journal.Entry entry = journal.entries.get(UUID.fromString(state.getString("reading")));
                    if (entry != null) openEntry(entry);
                }
            }
        }, "Не удалось открыть дневник. Файл оставлен без изменений.");
    }

    @Override protected void onResume() {
        super.onResume();
        today.setText("Сегодня, " + LocalDate.now().format(DateTimeFormatter.ofPattern("d MMMM", RU)));
    }

    @Override protected void onPause() {
        drafts.edit().putString("text", editor.getText().toString()).apply();
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putBoolean("history", showingHistory);
        out.putBoolean("expanded", expanded);
        out.putInt("start", editor.getSelectionStart());
        out.putInt("end", editor.getSelectionEnd());
        if (reading != null) out.putString("reading", reading.toString());
        super.onSaveInstanceState(out);
    }

    private void select(boolean past) {
        showingHistory = past;
        for (TextView tab : new TextView[]{writeTab, historyTab}) {
            boolean active = (tab == historyTab) == past;
            tab.setSelected(active);
            tab.setTextColor(active ? INK : MUTED);
            tab.setBackground(pill(active ? Color.WHITE : Color.TRANSPARENT, 26));
            tab.setElevation(active ? dp(2) : 0);
        }
        if (past) {
            hideKeyboard();
            render();
        }
        View page = past ? history : compose;
        (past ? compose : history).setVisibility(View.GONE);
        page.setVisibility(View.VISIBLE);
        page.setAlpha(0);
        page.setTranslationY(dp(8));
        page.animate().alpha(1).translationY(0).setDuration(210).start();
    }

    private void hideKeyboard() {
        editor.clearFocus();
        getSystemService(android.view.inputmethod.InputMethodManager.class)
                .hideSoftInputFromWindow(editor.getWindowToken(), 0);
    }

    private void update() {
        boolean enabled = journal != null && !busy && !editor.getText().toString().trim().isEmpty();
        save.setEnabled(enabled);
        save.setAlpha(enabled ? 1f : .38f);
        if (delete != null) delete.setEnabled(!busy);
        tagButton.setEnabled(journal != null && !busy);
        if (journal != null) selected.retainAll(journal.tags);
        tagButton.setText(selected.isEmpty() ? "# Теги" : hashtags(selected));
    }

    private void save() {
        String text = editor.getText().toString();
        Journal.Entry item = new Journal.Entry(UUID.randomUUID(), OffsetDateTime.now(), text, selected);
        Journal next = journal.copy();
        next.entries.put(item.id, item);
        task(() -> persist(next), result -> {
            journal = result;
            if (text.equals(editor.getText().toString())) {
                setDraftTags(Collections.emptySet());
                editor.setText("");
                drafts.edit().remove("text").apply();
                hideKeyboard();
            }
            if (showingHistory) render();
            toast("Запись сохранена");
        }, "Не удалось сохранить. Проверьте свободное место и размер дневника.");
    }

    private void render() {
        history.removeAllViews();
        if (journal == null || journal.entries.isEmpty()) {
            TextView empty = label(journal == null ? "Открываем дневник…" :
                    "Здесь появятся ваши записи\nпо дням", 17, MUTED, false);
            empty.setGravity(Gravity.CENTER);
            fill(history, empty);
            return;
        }
        List<Journal.Entry> rows = journal.history();
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setAdapter(new BaseAdapter() {
            public int getCount() { return rows.size(); }
            public Journal.Entry getItem(int i) { return rows.get(i); }
            public long getItemId(int i) { return i; }
            public View getView(int i, View reuse, ViewGroup parent) {
                Journal.Entry e = getItem(i);
                LinearLayout row = box(true);
                if (i == 0 || !getItem(i-1).date.toLocalDate().equals(e.date.toLocalDate()))
                    row.addView(label(e.date.format(DateTimeFormatter.ofPattern("d MMMM yyyy · EEEE", RU)),
                            17, INK, true), -1, dp(60));
                LinearLayout panel = box(true);
                panel.setPadding(dp(18), dp(14), dp(18), dp(18));
                panel.setBackground(pill(SOFT, 22));
                panel.addView(label(e.date.format(DateTimeFormatter.ofPattern("HH:mm")), 13, MUTED, true));
                if (!e.tags.isEmpty()) panel.addView(label(hashtags(e.tags), 14, MUTED, true));
                TextView body = label(e.text, 17, INK, false);
                body.setPadding(0, dp(6), 0, 0);
                body.setLineSpacing(dp(3), 1);
                body.setMaxLines(5);
                body.setEllipsize(TextUtils.TruncateAt.END);
                panel.addView(body);
                row.addView(panel);
                row.setPadding(0, 0, 0, dp(10));
                return row;
            }
        });
        list.setOnItemClickListener((parent, view, index, id) -> openEntry(rows.get(index)));
        fill(history, list);
    }

    private void focusMode(boolean active) {
        top.setVisibility(active ? View.GONE : View.VISIBLE);
        tabs.setVisibility(active ? View.GONE : View.VISIBLE);
    }

    private void expandEditor(boolean active) {
        expanded = active;
        focusMode(active);
        expand.setText(active ? "Свернуть" : "Развернуть");
        card.setBackground(active ? null : pill(SOFT, 26));
        int inset = active ? 0 : dp(12);
        card.setPadding(active ? 0 : dp(16), inset, inset, inset);
        editor.post(() -> editor.bringPointIntoView(editor.getSelectionEnd()));
    }

    private void openEntry(Journal.Entry entry) {
        reading = entry.id;
        focusMode(true);
        history.setVisibility(View.GONE);
        LinearLayout toolbar = box(false);
        toolbar.addView(action("← Назад", this::closeEntry));
        fill(toolbar, new Space(this));
        delete = action("Удалить", () -> confirmDelete(entry));
        delete.setTextColor(0xffbb2929);
        delete.setEnabled(!busy);
        toolbar.addView(delete);
        reader.addView(toolbar, -1, dp(54));

        ScrollView scroll = new ScrollView(this);
        LinearLayout page = box(true);
        String stamp = entry.date.format(DateTimeFormatter.ofPattern("d MMMM yyyy · HH:mm", RU));
        page.addView(label(stamp, 16, MUTED, true), -1, dp(52));
        TextView tags = action(entry.tags.isEmpty() ? "+ Теги" : hashtags(entry.tags),
                () -> { if (!busy) chooseTags(entry); });
        tags.setBackground(pill(SOFT, 20));
        page.addView(tags, -2, -2);
        TextView body = label(entry.text, 19, INK, false);
        body.setTextIsSelectable(true);
        body.setLineSpacing(dp(5), 1);
        body.setPadding(0, dp(8), 0, dp(32));
        page.addView(body);
        scroll.addView(page);
        fill(reader, scroll);
        reader.setVisibility(View.VISIBLE);
        reader.setAlpha(0);
        reader.animate().alpha(1).setDuration(180).start();
    }

    private void closeEntry() {
        reader.setVisibility(View.GONE);
        reader.removeAllViews();
        reading = null;
        delete = null;
        focusMode(false);
        history.setVisibility(View.VISIBLE);
    }

    private void confirmDelete(Journal.Entry entry) {
        new AlertDialog.Builder(this).setTitle("Удалить запись?")
                .setMessage("Отменить удаление нельзя.")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Удалить", (dialog, which) -> {
                    Journal snapshot = journal;
                    task(() -> persist(snapshot.without(entry.id)), result -> {
                        journal = result;
                        if (entry.id.equals(reading)) closeEntry();
                        if (showingHistory) render();
                        toast("Запись удалена");
                    }, "Не удалось удалить запись");
                }).show();
    }

    @Override public void onBackPressed() {
        if (reading != null) closeEntry();
        else if (expanded) expandEditor(false);
        else super.onBackPressed();
    }

    private String hashtags(Set<String> names) {
        return "#" + TextUtils.join("  #", names);
    }

    private void setDraftTags(Set<String> names) {
        selected.clear();
        selected.addAll(names);
        drafts.edit().putStringSet("tags", new LinkedHashSet<>(selected)).apply();
        update();
    }

    private void chooseTags(Journal.Entry entry) {
        String[] names = journal.tags.toArray(new String[0]);
        Set<String> choice = new LinkedHashSet<>(entry == null ? selected : entry.tags);
        boolean[] checked = new boolean[names.length];
        for (int i = 0; i < names.length; i++) checked[i] = choice.contains(names[i]);
        AlertDialog.Builder picker = new AlertDialog.Builder(this).setTitle("Теги записи");
        if (names.length == 0) picker.setMessage("Добавьте первый тег в разделе «Управление».");
        else picker.setMultiChoiceItems(names, checked, (d, i, enabled) -> {
            if (enabled) choice.add(names[i]);
            else choice.remove(names[i]);
        });
        picker.setNegativeButton("Отмена", null)
                .setPositiveButton("Готово", (d, i) -> applyTags(entry, choice, null))
                .setNeutralButton("Управление", (d, i) -> applyTags(entry, choice, this::manageTags))
                .show();
    }

    private void applyTags(Journal.Entry entry, Set<String> choice, Runnable after) {
        if (entry == null) setDraftTags(choice);
        else if (!entry.tags.equals(choice)) {
            Journal next = journal.copy();
            next.entries.put(entry.id, new Journal.Entry(entry.id, entry.date, entry.text, choice));
            saveTags(next, after);
            return;
        }
        if (after != null) after.run();
    }

    private void saveTags(Journal next, Runnable after) {
        task(() -> persist(next), result -> {
            journal = result;
            Set<String> remaining = new LinkedHashSet<>(selected);
            remaining.retainAll(result.tags);
            setDraftTags(remaining);
            if (showingHistory) render();
            if (reading != null) {
                Journal.Entry current = result.entries.get(reading);
                closeEntry();
                openEntry(current);
            }
            if (after != null) after.run();
        }, "Не удалось сохранить теги");
    }

    private void manageTags() {
        String[] names = journal.tags.toArray(new String[0]);
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle("Управление тегами");
        if (names.length == 0) dialog.setMessage("Тегов пока нет");
        else {
            String[] rows = new String[names.length];
            for (int i = 0; i < names.length; i++) rows[i] = "Удалить  #" + names[i];
            dialog.setItems(rows, (d, i) -> new AlertDialog.Builder(this)
                    .setTitle("Удалить тег «" + names[i] + "»?")
                    .setMessage("Тег исчезнет из всех записей. Текст записей сохранится.")
                    .setNegativeButton("Отмена", (cancel, button) -> manageTags())
                    .setPositiveButton("Удалить", (confirm, button) ->
                            saveTags(journal.withoutTag(names[i]), this::manageTags)).show());
        }
        dialog.setNegativeButton("Закрыть", null)
                .setPositiveButton("+ Добавить", (d, i) -> addTag()).show();
    }

    private void addTag() {
        EditText input = new EditText(this);
        input.setHint("Название тега");
        input.setSingleLine();
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Новый тег")
                .setView(input).setNegativeButton("Отмена", null)
                .setPositiveButton("Добавить", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String name;
            try { name = Journal.normalize(input.getText().toString()); }
            catch (IllegalArgumentException ex) {
                input.setError("Введите от 1 до 40 символов");
                return;
            }
            Journal next = journal.copy();
            if (!next.tags.add(name)) {
                input.setError("Такой тег уже есть");
                return;
            }
            dialog.dismiss();
            saveTags(next, this::manageTags);
        });
    }

    private void menu() {
        if (busy || journal == null) { toast("Дневник пока недоступен"); return; }
        new AlertDialog.Builder(this).setTitle("Данные дневника")
                .setItems(new String[]{"Сохранить и поделиться JSON", "Импортировать JSON", "Управление тегами"}, (d, i) -> {
                    if (i == 2) { manageTags(); return; }
                    Intent pick = new Intent(i == 0 ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT);
                    pick.addCategory(Intent.CATEGORY_OPENABLE);
                    pick.setType(i == 0 ? "application/json" : "*/*");
                    if (i == 0) pick.putExtra(Intent.EXTRA_TITLE, "diary-" + LocalDate.now() + ".json");
                    try { startActivityForResult(pick, i == 0 ? EXPORT : IMPORT); }
                    catch (ActivityNotFoundException e) { toast("Файловый менеджер недоступен"); }
                }).show();
    }

    @Override protected void onActivityResult(int request, int code, Intent data) {
        super.onActivityResult(request, code, data);
        if (code != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        // Queue behind initial loading if Android recreated the activity in the picker.
        if (busy) {
            root.postDelayed(() -> { if (!isDestroyed()) onActivityResult(request, code, data); }, 100);
            return;
        }
        if (journal == null) { toast("Дневник недоступен"); return; }
        Journal snapshot = journal;
        if (request == EXPORT) {
            task(() -> {
                try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                    out.write(snapshot.encode().getBytes(StandardCharsets.UTF_8));
                }
                return uri;
            }, saved -> new AlertDialog.Builder(this).setTitle("Файл сохранён")
                    .setMessage("JSON содержит все записи в открытом виде.")
                    .setNegativeButton("Готово", null)
                    .setPositiveButton("Поделиться", (d, i) -> {
                        Intent send = new Intent(Intent.ACTION_SEND).setType("application/json")
                                .putExtra(Intent.EXTRA_STREAM, saved)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(send, "Поделиться дневником"));
                    }).show(), "Не удалось записать файл");
        } else if (request == IMPORT) {
            task(() -> snapshot.merge(read(getContentResolver().openInputStream(uri))), merged -> {
                int added = merged.entries.size() - snapshot.entries.size();
                boolean changed = !merged.tags.equals(snapshot.tags);
                if (added == 0 && !changed) {
                    for (Journal.Entry e : merged.entries.values())
                        if (snapshot.entries.get(e.id) != e) { changed = true; break; }
                    if (!changed) { toast("Новых записей и тегов нет"); return; }
                }
                new AlertDialog.Builder(this).setTitle("Импортировать записи и теги?")
                        .setMessage("Новых записей: " + added + ". Теги объединятся.")
                        .setNegativeButton("Отмена", null)
                        .setPositiveButton("Добавить", (d, i) -> task(() -> persist(merged), result -> {
                            journal = result;
                            select(true);
                            toast("Импорт завершён");
                        }, "Не удалось сохранить дневник. Лимит — 16 МБ.")).show();
            }, "Проверьте формат JSON, размер файла и совпадения ID. Дневник не изменён.");
        }
    }

    private String read(InputStream stream) throws IOException {
        try (InputStream in = stream; ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) != -1) {
                if (bytes.size() + n > Journal.LIMIT) throw new IOException();
                bytes.write(buffer, 0, n);
            }
            return StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes.toByteArray())).toString();
        }
    }

    private Journal persist(Journal next) throws Exception {
        byte[] bytes = next.encode().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > Journal.LIMIT) throw new IOException();
        FileOutputStream out = file.startWrite();
        try {
            out.write(bytes);
            out.getFD().sync();
            file.finishWrite(out);
        } catch (IOException e) {
            file.failWrite(out);
            throw e;
        }
        return next;
    }

    private <T> void task(Callable<T> work, java.util.function.Consumer<T> success, String error) {
        busy = true;
        update();
        IO.execute(() -> {
            try {
                T value = work.call();
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    busy = false;
                    success.accept(value);
                    update();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    busy = false;
                    update();
                    toast(error);
                });
            }
        });
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
}
