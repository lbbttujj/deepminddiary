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
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        initialState = state;
        lock();
    }

    private Bundle initialState;
    private Dialog gate;
    private EditText codeField;
    private boolean resumed;
    private final Queue<Runnable> pending = new ArrayDeque<>();

    private static final int CAMERA_REQUEST = 83;
    private FrontPreview preview;
    private TextView cameraNotice;
    private boolean cameraOn, permissionRequested, savingFrame, permissionPending;
    private final Runnable capture = this::photographFailure;
    private final Runnable timeout = this::stopCamera;

    private String[] photoPermissions() {
        return android.os.Build.VERSION.SDK_INT >= 29
                ? new String[]{android.Manifest.permission.CAMERA}
                : new String[]{android.Manifest.permission.CAMERA, android.Manifest.permission.WRITE_EXTERNAL_STORAGE};
    }

    private boolean canPhotograph() {
        for (String name : photoPermissions())
            if (checkSelfPermission(name) != android.content.pm.PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    private void startLockCamera() {
        if (!resumed || gate == null || cameraOn || savingFrame || isFinishing()) return;
        if (!canPhotograph()) {
            if (!permissionRequested) {
                permissionRequested = permissionPending = true;
                requestPermissions(photoPermissions(), CAMERA_REQUEST);
            }
            return;
        }
        cameraOn = true;
        cameraNotice.setVisibility(View.VISIBLE);
        cameraNotice.postDelayed(timeout, 8000);
        preview.start();
    }

    @Override public void onRequestPermissionsResult(int request, String[] names, int[] results) {
        super.onRequestPermissionsResult(request, names, results);
        if (request != CAMERA_REQUEST || !permissionPending) return;
        permissionPending = canPhotograph();
        resumePendingPhoto();
    }

    private void resumePendingPhoto() {
        if (resumed && permissionPending && canPhotograph()) {
            permissionPending = false;
            startLockCamera();
        }
    }

    private void stopCamera() {
        cameraOn = false;
        if (preview != null) preview.stop();
        if (cameraNotice != null) {
            cameraNotice.removeCallbacks(capture);
            cameraNotice.removeCallbacks(timeout);
            cameraNotice.setVisibility(View.GONE);
        }
    }

    private void photographFailure() {
        if (!cameraOn || !resumed || savingFrame) return;
        Bitmap frame = cameraNotice.isShown() ? preview.frame() : null;
        stopCamera();
        if (frame == null) return;
        savingFrame = true;
        IO.execute(() -> {
            boolean saved = FrontPreview.save(getContentResolver(), frame);
            runOnUiThread(() -> {
                savingFrame = false;
                if (!isDestroyed() && gate != null && resumed)
                    toast(saved ? "Фото в галерее" : "Не удалось сохранить фото");
            });
        });
    }

    private void lock() {
        if (root != null) root.setVisibility(View.INVISIBLE);
        if (gate != null) {
            codeField.setText("");
            return;
        }
        gate = new Dialog(this, android.R.style.Theme_Material_Light_NoActionBar);
        gate.setCancelable(false);
        gate.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        gate.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        LinearLayout panel = box(true);
        panel.setGravity(Gravity.CENTER);
        panel.setBackgroundColor(Color.WHITE);
        panel.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        cameraNotice = label("Неверный PIN. Через 1 секунду фронтальная камера сделает фото и сохранит его в галерею.", 15, INK, true);
        cameraNotice.setGravity(Gravity.CENTER);
        cameraNotice.setPadding(dp(18), dp(8), dp(18), dp(8));
        cameraNotice.setVisibility(View.GONE);
        TextureView lens = new TextureView(this);
        lens.setVisibility(View.GONE);

        preview = new FrontPreview(lens, this::stopCamera, () -> {
            if (cameraOn && resumed) cameraNotice.postDelayed(capture, 1000);
        });
        TextView prompt = label("Введите PIN-код", 21, INK, true);
        prompt.setGravity(Gravity.CENTER);
        panel.addView(prompt, -1, dp(44));
        codeField = field("");
        codeField.setGravity(Gravity.CENTER);
        codeField.setTextSize(24);
        codeField.setLetterSpacing(.35f);
        codeField.setSaveEnabled(false);
        codeField.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        codeField.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4)});
        codeField.setContentDescription("PIN-код из четырёх цифр");
        panel.addView(codeField, dp(212), dp(60));
        TextView error = label("", 15, 0xffb62929, false);
        error.setGravity(Gravity.CENTER);
        panel.addView(error, -1, dp(44));
        codeField.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int start,int n,int after) {}
            public void onTextChanged(CharSequence s,int start,int before,int n) {}
            public void afterTextChanged(Editable s) {
                if (s.length() != 4) return;
                if (!resumed || !Pin.matches(s.toString(), getString(R.string.pin_digest))) {
                    s.clear();
                    error.setText("нет, маленькая жирная жопа)");
                    startLockCamera();
                    return;
                }
                permissionPending = false;
                stopCamera();
                preview = null;
                cameraNotice = null;
                gate.dismiss();
                gate = null;
                codeField = null;
                if (root == null) {
                    openDiary(initialState);
                    initialState = null;
                }
                root.setVisibility(View.VISIBLE);
                refreshDay();
                while (gate == null && !pending.isEmpty()) pending.remove().run();
            }
        });
        ScrollView gateScroll = new ScrollView(this);
        gateScroll.setFillViewport(true);
        gateScroll.addView(panel);
        LinearLayout screen = box(true);
        screen.setBackgroundColor(Color.WHITE);
        screen.addView(cameraNotice, -1, -2);
        LinearLayout.LayoutParams placement = new LinearLayout.LayoutParams(dp(84), dp(84));
        placement.gravity = Gravity.CENTER_HORIZONTAL;
        screen.addView(lens, placement);
        fill(screen, gateScroll);
        gate.setContentView(screen);
        gate.show();
        gate.getWindow().setLayout(-1, -1);
        codeField.requestFocus();
    }

    private void whenUnlocked(Runnable action) {
        if (isDestroyed() || isFinishing()) return;
        if (gate == null) action.run();
        else pending.add(action);
    }

    @Override protected void onDestroy() {
        stopCamera();
        if (gate != null) gate.dismiss();
        pending.clear();
        super.onDestroy();
    }

    private EditText draftTitle, revisionTitle;

    private EditText titleField(String value) {
        EditText input = new EditText(this);
        input.setSingleLine();
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_NEXT);
        input.setBackground(null);
        input.setHint("Заголовок");
        input.setContentDescription("Необязательный заголовок");
        input.setHintTextColor(MUTED);
        input.setTextColor(INK);
        input.setTextSize(21);
        input.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        input.setText(value);
        return input;
    }

    private void openDiary(Bundle state) {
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
        draftTitle = titleField(drafts.getString("title", ""));
        card.addView(draftTitle, -1, dp(46));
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
        setupSearch(state);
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
                    if (entry != null) {
                        openEntry(entry);
                        Bundle draft = (Bundle)getLastNonConfigurationInstance();
                        if (draft != null && entry.id.toString().equals(draft.getString("id")))
                            editEntry(entry, draft);
                    }
                }
            }
        }, "Не удалось открыть дневник. Файл оставлен без изменений.");
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        resumePendingPhoto();
        if (gate == null) refreshDay();
    }

    private void refreshDay() {
        today.setText("Сегодня, " + LocalDate.now().format(DateTimeFormatter.ofPattern("d MMMM", RU)));
    }

    @Override protected void onPause() {
        resumed = false;
        stopCamera();
        if (!isFinishing()) lock();
        if (editor != null) drafts.edit().putString("title", draftTitle.getText().toString())
                .putString("text", editor.getText().toString()).apply();
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        if (root == null) {
            if (initialState != null) out.putAll(initialState);
            super.onSaveInstanceState(out);
            return;
        }
        out.putString("query", search.getText().toString());
        if (day != null) out.putString("day", day.toString());
        out.putStringArrayList("filters", new ArrayList<>(filters));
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
        draftTitle.clearFocus();
        editor.clearFocus();
        getSystemService(android.view.inputmethod.InputMethodManager.class)
                .hideSoftInputFromWindow(editor.getWindowToken(), 0);
    }

    private void update() {
        boolean enabled = journal != null && !busy && !editor.getText().toString().trim().isEmpty();
        if (revision != null) {
            revision.setEnabled(!busy);
            revisionTitle.setEnabled(!busy);
        }
        save.setEnabled(enabled);
        save.setAlpha(enabled ? 1f : .38f);
        if (delete != null) delete.setEnabled(!busy);
        tagButton.setEnabled(journal != null && !busy);
        if (journal != null) selected.retainAll(journal.tags);
        tagButton.setText(selected.isEmpty() ? "# Теги" : hashtags(selected));
    }

    private void save() {
        String text = editor.getText().toString();
        String title = draftTitle.getText().toString();
        Journal.Entry item = new Journal.Entry(UUID.randomUUID(), OffsetDateTime.now(), text, title, selected);
        Journal next = journal.copy();
        next.entries.put(item.id, item);
        task(() -> persist(next), result -> {
            journal = result;
            if (text.equals(editor.getText().toString()) && title.contentEquals(draftTitle.getText())) {
                draftTitle.setText("");
                setDraftTags(Collections.emptySet());
                editor.setText("");
                drafts.edit().remove("text").remove("title").apply();
                hideKeyboard();
            }
            if (showingHistory) render();
            toast("Запись сохранена");
        }, "Не удалось сохранить. Проверьте свободное место и размер дневника.");
    }

    private LinearLayout results;
    private EditText search;
    private TextView dateButton, filterButton, reset;
    private LocalDate day;
    private final Set<String> filters = new LinkedHashSet<>();
    private int generation;

    private EditText field(String hint) {
        EditText input = new EditText(this);
        input.setSingleLine();
        input.setTextSize(16);
        input.setTextColor(INK);
        input.setHintTextColor(MUTED);
        input.setHint(hint);
        input.setBackground(pill(SOFT, 24));
        input.setPadding(dp(16), 0, dp(12), 0);
        return input;
    }

    private void setupSearch(Bundle state) {
        search = field("Поиск по записям");
        if (state != null) {
            search.setText(state.getString("query", ""));
            if (state.containsKey("day")) day = LocalDate.parse(state.getString("day"));
            if (state.containsKey("filters")) filters.addAll(state.getStringArrayList("filters"));
        }
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        search.setOnEditorActionListener((v, id, event) -> { hideKeyboard(); return true; });
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int start,int n,int after) {}
            public void onTextChanged(CharSequence s,int start,int before,int n) {}
            public void afterTextChanged(Editable s) { render(); }
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(48));
        params.topMargin = dp(12);
        history.addView(search, params);
        LinearLayout bar = box(false);
        dateButton = action("Дата", () -> {
            LocalDate initial = day == null ? LocalDate.now() : day;
            new DatePickerDialog(this, (picker, y, m, d) -> {
                day = LocalDate.of(y, m + 1, d);
                render();
            }, initial.getYear(), initial.getMonthValue()-1, initial.getDayOfMonth()).show();
        });
        filterButton = action("Теги", () -> {
            if (journal != null && !busy) tagSheet(null, false, true);
        });
        reset = action("Сбросить", () -> {
            day = null;
            filters.clear();
            search.setText("");
            hideKeyboard();
        });
        for (TextView button : new TextView[]{dateButton, filterButton, reset}) {
            button.setPadding(dp(6), 0, dp(6), 0);
            button.setTextSize(14);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(44), 1);
            lp.setMarginEnd(dp(4));
            bar.addView(button, lp);
        }
        history.addView(bar, -1, dp(56));
        results = box(true);
        fill(history, results);
    }

    private void styleFilter(TextView button, String title, boolean active) {
        button.setText(title);
        button.setBackground(pill(active ? INK : SOFT, 24));
        button.setTextColor(active ? Color.WHITE : INK);
    }

    private void render() {
        int request = ++generation;
        Journal source = journal;
        if (source != null) filters.retainAll(source.tags);
        LocalDate date = day;
        String query = search.getText().toString().trim();
        Set<String> tags = new LinkedHashSet<>(filters);
        styleFilter(dateButton, date == null ? "Дата" :
                date.format(DateTimeFormatter.ofPattern("dd.MM.yy")), date != null);
        styleFilter(filterButton, tags.isEmpty() ? "Теги" : "Теги · " + tags.size(), !tags.isEmpty());
        reset.setVisibility(date == null && tags.isEmpty() && query.isEmpty() ? View.INVISIBLE : View.VISIBLE);
        if (source == null || source.entries.isEmpty()) {
            showRows(Collections.emptyList());
            return;
        }
        search.postDelayed(() -> {
            if (request != generation || isDestroyed()) return;
            IO.execute(() -> {
                List<Journal.Entry> rows = source.search(query, date, tags);
                runOnUiThread(() -> {
                    if (request == generation && !isDestroyed()) showRows(rows);
                });
            });
        }, query.isEmpty() ? 0 : 160);
    }

    private void showRows(List<Journal.Entry> rows) {
        results.removeAllViews();
        if (rows.isEmpty()) {
            TextView empty = label(journal == null ? "Открываем дневник…" :
                    journal.entries.isEmpty() ? "Здесь появятся ваши записи\nпо дням" :
                    "Ничего не найдено\nПопробуйте изменить фильтры", 17, MUTED, false);
            empty.setGravity(Gravity.CENTER);
            fill(results, empty);
            return;
        }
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
                if (!e.title.isEmpty()) {
                    TextView heading = label(e.title, 19, INK, true);
                    heading.setMaxLines(2);
                    heading.setEllipsize(TextUtils.TruncateAt.END);
                    heading.setPadding(0, dp(6), 0, 0);
                    panel.addView(heading);
                }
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
        fill(results, list);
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
        if (journal.entries.get(entry.id) != entry) { render(); return; }
        hideKeyboard();
        reading = entry.id;
        focusMode(true);
        history.setVisibility(View.GONE);
        LinearLayout toolbar = box(false);
        toolbar.addView(action("← Назад", this::closeEntry));
        TextView edit = action("Изменить", () -> editEntry(entry, null));
        edit.setBackground(pill(SOFT, 24));
        fill(toolbar, edit);
        delete = action("Удалить", () -> confirmDelete(entry));
        delete.setTextColor(0xffbb2929);
        delete.setEnabled(!busy);
        toolbar.addView(delete);
        for (int i = 0; i < toolbar.getChildCount(); i++)
            toolbar.getChildAt(i).setPadding(dp(6), 0, dp(6), 0);
        reader.addView(toolbar, -1, dp(54));

        ScrollView scroll = new ScrollView(this);
        LinearLayout page = box(true);
        String stamp = entry.date.format(DateTimeFormatter.ofPattern("d MMMM yyyy · HH:mm", RU));
        page.addView(label(stamp, 16, MUTED, true), -1, dp(52));
        if (!entry.title.isEmpty()) {
            TextView heading = label(entry.title, 24, INK, true);
            heading.setPadding(0, 0, 0, dp(12));
            heading.setTextIsSelectable(true);
            page.addView(heading);
        }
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

    private EditText revision;
    private TextView revisionTags;
    private final Set<String> revisedTags = new LinkedHashSet<>();
    private final Set<String> availableTags = new LinkedHashSet<>();

    @Override public Object onRetainNonConfigurationInstance() {
        if (revision == null) return null;
        Bundle draft = new Bundle();
        draft.putString("id", reading.toString());
        draft.putString("title", revisionTitle.getText().toString());
        draft.putString("body", revision.getText().toString());
        draft.putInt("cursor", revision.getSelectionEnd());
        draft.putStringArrayList("tags", new ArrayList<>(revisedTags));
        draft.putStringArrayList("available", new ArrayList<>(availableTags));
        return draft;
    }

    private void editEntry(Journal.Entry entry, Bundle retained) {
        if (busy) return;
        reader.removeAllViews();
        delete = null;
        revisedTags.clear();
        availableTags.clear();
        revisedTags.addAll(retained == null ? entry.tags : retained.getStringArrayList("tags"));
        availableTags.addAll(retained == null ? journal.tags : retained.getStringArrayList("available"));
        LinearLayout bar = box(false);
        bar.addView(action("Отмена", this::cancelEdit));
        fill(bar, new Space(this));
        TextView commit = action("Сохранить", () -> saveEdit(entry));
        commit.setBackground(pill(INK, 26));
        commit.setTextColor(Color.WHITE);
        bar.addView(commit);
        reader.addView(bar, -1, dp(58));
        reader.addView(label(entry.date.format(DateTimeFormatter.ofPattern("d MMMM yyyy · HH:mm", RU)),
                15, MUTED, true), -1, dp(42));
        revisionTitle = titleField(retained == null ? entry.title : retained.getString("title"));
        reader.addView(revisionTitle, -1, dp(46));
        revision = new EditText(this);
        revision.setBackground(null);
        revision.setGravity(Gravity.TOP | Gravity.START);
        revision.setTextColor(INK);
        revision.setTextSize(18);
        revision.setHint("Текст записи");
        revision.setLineSpacing(dp(4), 1);
        revision.setInputType(editor.getInputType());
        revision.setImeOptions(editor.getImeOptions());
        revision.setText(retained == null ? entry.text : retained.getString("body"));
        int cursor = retained == null ? revision.length() : retained.getInt("cursor");
        revision.setSelection(Math.max(0, Math.min(cursor, revision.length())));
        fill(reader, revision);
        revisionTags = action("", () -> { if (!busy) chooseTags(entry); });
        revisionTags.setBackground(pill(SOFT, 24));
        revisionTags.setSingleLine();
        revisionTags.setEllipsize(TextUtils.TruncateAt.END);
        refreshRevisionTags();
        reader.addView(revisionTags, -2, dp(48));
        revision.requestFocus();
    }

    private void refreshRevisionTags() {
        revisionTags.setText(revisedTags.isEmpty() ? "+ Теги" : hashtags(revisedTags));
    }

    private void finishEdit(Journal.Entry entry) {
        revisionTitle = null;
        revision = null;
        revisionTags = null;
        closeEntry();
        openEntry(entry);
    }

    private void cancelEdit() {
        if (busy) return;
        Journal.Entry entry = journal.entries.get(reading);
        if (entry.title.contentEquals(revisionTitle.getText()) && entry.text.contentEquals(revision.getText()) && entry.tags.equals(revisedTags)
                && journal.tags.equals(availableTags)) {
            finishEdit(entry);
            return;
        }
        new AlertDialog.Builder(this).setTitle("Отменить изменения?")
                .setMessage("Запись останется в прежнем виде.")
                .setNegativeButton("Продолжить", null)
                .setPositiveButton("Отменить изменения", (d, i) -> finishEdit(entry)).show();
    }

    private void saveEdit(Journal.Entry entry) {
        if (busy) return;
        String text = revision.getText().toString();
        if (text.trim().isEmpty()) {
            revision.setError("Введите текст записи");
            return;
        }
        Journal next = journal.edit(entry.id, text, revisionTitle.getText().toString(), revisedTags);
        next.tags.addAll(availableTags);
        task(() -> persist(next), result -> {
            journal = result;
            finishEdit(result.entries.get(entry.id));
            render();
            toast("Изменения сохранены");
        }, "Не удалось сохранить изменения. Попробуйте ещё раз.");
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
        if (revision != null) cancelEdit();
        else if (reading != null) closeEntry();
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

    private void chooseTags(Journal.Entry entry) { tagSheet(entry, false, false); }
    private void manageTags() { tagSheet(null, true, false); }

    private void tagSheet(Journal.Entry entry, boolean manage, boolean filtering) {
        hideKeyboard();
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = box(true);
        panel.setBackground(pill(Color.WHITE, 28));
        panel.setPadding(dp(18), dp(12), dp(18), dp(18));
        TextView title = label(filtering ? "Фильтр по тегам" : manage ? "Мои теги" :
                "Теги записи", 21, INK, true);
        panel.addView(title, -1, dp(48));
        Set<String> choice = new LinkedHashSet<>(filtering ? filters :
                entry == null ? selected : revision != null ? revisedTags : entry.tags);
        Journal next = journal.copy();
        if (revision != null) next.tags.addAll(availableTags);
        LinearLayout list = box(true);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        EditText input = field("Название тега");
        LinearLayout add = box(false);
        fill(add, input);
        TextView plus = action("＋", () -> {});
        plus.setTextSize(22);
        plus.setContentDescription("Добавить тег");
        plus.setPadding(0,0,0,0);
        styleFilter(plus, "＋", true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(48), dp(48));
        lp.setMarginStart(dp(8));
        add.addView(plus, lp);
        if (!filtering) panel.addView(add, -1, dp(58));
        else panel.addView(label("Записи со всеми выбранными тегами", 14, MUTED, false));
        fill(panel, scroll);

        class Rows {
            void refresh() {
                list.removeAllViews();
                if (next.tags.isEmpty()) list.addView(label("Тегов пока нет", 16, MUTED, false), -1, dp(64));
                for (String name : next.tags) {
                    LinearLayout row = box(false);
                    TextView text = label("# " + name, 16, INK, true);
                    text.setPadding(dp(14), dp(12), dp(6), dp(12));
                    row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
                    TextView mark = label("", 20, INK, true);
                    mark.setGravity(Gravity.CENTER);
                    row.addView(mark, dp(48), dp(48));
                    Runnable paint = () -> {
                        boolean active = !manage && choice.contains(name);
                        row.setBackground(pill(active ? INK : SOFT, 20));
                        text.setTextColor(active ? Color.WHITE : INK);
                        mark.setText(manage ? "−" : active ? "✓" : "+");
                        mark.setTextColor(manage ? 0xffb62929 : active ? Color.WHITE : MUTED);
                        row.setSelected(active);
                        row.setContentDescription((manage ? "Удалить тег " : "Тег ") + name);
                    };
                    paint.run();
                    row.setOnClickListener(v -> {
                        if (manage) {
                            new AlertDialog.Builder(MainActivity.this)
                                    .setTitle("Удалить тег «" + name + "»?")
                                    .setMessage("Текст всех записей сохранится.")
                                    .setNegativeButton("Отмена", null)
                                    .setPositiveButton("Удалить", (d, i) -> {
                                        next.tags.remove(name);
                                        refresh();
                                    }).show();
                        } else {
                            if (!choice.add(name)) choice.remove(name);
                            paint.run();
                            row.setAlpha(.65f);
                            row.animate().alpha(1).setDuration(150).start();
                        }
                    });
                    LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
                    layout.topMargin = dp(8);
                    list.addView(row, layout);
                }
            }

            boolean create() {
                String name;
                try { name = Journal.normalize(input.getText().toString()); }
                catch (IllegalArgumentException ex) {
                    input.setError("Введите от 1 до 40 символов");
                    return false;
                }
                if (!next.tags.add(name)) {
                    input.setError("Такой тег уже есть");
                    return false;
                }
                if (!manage) choice.add(name);
                input.setText("");
                refresh();
                scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
                return true;
            }
        }
        Rows rows = new Rows();
        rows.refresh();
        plus.setOnClickListener(v -> rows.create());
        input.setOnEditorActionListener((v, id, key) -> { rows.create(); return true; });
        LinearLayout actions = box(false);
        actions.addView(action(filtering ? "Сбросить" : "Отмена", () -> {
            dialog.dismiss();
            if (filtering) { filters.clear(); render(); }
        }));
        TextView done = action(filtering ? "Применить" : "Готово", () -> {
            if (!input.getText().toString().trim().isEmpty() && !rows.create()) return;
            dialog.dismiss();
            if (filtering) {
                filters.clear();
                filters.addAll(choice);
                render();
                return;
            }
            if (revision != null) {
                revisedTags.clear();
                revisedTags.addAll(choice);
                availableTags.addAll(next.tags);
                refreshRevisionTags();
                return;
            }
            Journal changed = next;
            for (String tag : journal.tags)
                if (!next.tags.contains(tag)) changed = changed.withoutTag(tag);
            if (entry != null)
                changed.entries.put(entry.id, new Journal.Entry(entry.id, entry.date, entry.text, entry.title, choice));
            if (entry == null && !manage && changed.tags.equals(journal.tags)) setDraftTags(choice);
            else saveTags(changed, entry == null && !manage ? () -> setDraftTags(choice) : null);
        });
        done.setBackground(pill(INK, 26));
        done.setTextColor(Color.WHITE);
        fill(actions, done);
        LinearLayout.LayoutParams bottom = new LinearLayout.LayoutParams(-1, dp(50));
        bottom.topMargin = dp(12);
        panel.addView(actions, bottom);
        dialog.setContentView(panel);
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setGravity(Gravity.BOTTOM);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        window.setDimAmount(.32f);
        dialog.show();
        window.setLayout(-1, Math.min(dp(520), (int)(getResources().getDisplayMetrics().heightPixels * .86)));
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
        whenUnlocked(() -> handleDocument(request, code, data));
    }

    private void handleDocument(int request, int code, Intent data) {
        if (code != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        // Queue behind initial loading if Android recreated the activity in the picker.
        if (busy) {
            root.postDelayed(() -> { whenUnlocked(() -> handleDocument(request, code, data)); }, 100);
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
                runOnUiThread(() -> whenUnlocked(() -> {
                    if (isDestroyed()) return;
                    busy = false;
                    success.accept(value);
                    update();
                }));
            } catch (Exception e) {
                runOnUiThread(() -> whenUnlocked(() -> {
                    if (isDestroyed()) return;
                    busy = false;
                    update();
                    toast(error);
                }));
            }
        });
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
}
