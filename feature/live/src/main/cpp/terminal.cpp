#include <jni.h>

#include <algorithm>
#include <cstdint>
#include <cstring>
#include <vector>

#include <ghostty/vt.h>

// One terminal, driven from one thread. Kotlin asks for a frame when it is ready to draw one, and
// gets every visible row with a fingerprint, so rows it already has cost it nothing.

namespace {

constexpr size_t kScrollbackBytes = 10'000'000;
constexpr uint16_t kOverscan = 12;

// The layout of a frame, in 32-bit words. TerminalFrame.kt reads the same layout.
enum Header : int {
  kCols, kRows, kRowCount, kFirstRow, kCursorX, kCursorY, kCursorFlags, kCursorStyle, kForeground, kBackground,
  kCursorColor, kRowsAbove, kRowsBelow, kModes, kSelected, kSelectStartX, kSelectStartY, kSelectEndX, kSelectEndY,
  kHeaderWords,
};
constexpr int kRowWords = 3;
constexpr int kCellWords = 5;
constexpr int kRowWraps = 1;

enum CellFlag : uint32_t {
  kBold = 1, kItalic = 2, kStrike = 4, kOverline = 8, kWide = 16, kLink = 32, kHidden = 64, kSkip = 128, kBlink = 256,
  kUnderlineShift = 12,
};

enum Mode : int { kPasteMarkers = 1, kAlternate = 2, kMouse = 4, kAlternateScroll = 8, kHeld = 16, kAtBottom = 32 };

struct Session {
  GhosttyTerminal terminal = nullptr;
  GhosttyRenderState render = nullptr;
  GhosttyRenderStateRowIterator rows = nullptr;
  GhosttyRenderStateRowCells cells = nullptr;
  GhosttyMouseEncoder mouse = nullptr;
  GhosttyMouseEvent mouse_event = nullptr;
  // The part of a selection that a drag never lets go of.
  GhosttyTrackedGridRef anchor_start = nullptr;
  GhosttyTrackedGridRef anchor_end = nullptr;
  std::vector<uint8_t> replies;
  std::vector<uint8_t> input;
  uint32_t cell_width = 1;
  uint32_t cell_height = 1;
  bool held = false;
  bool dark = true;
};

Session* From(jlong handle) { return reinterpret_cast<Session*>(static_cast<intptr_t>(handle)); }

bool Ok(GhosttyResult result) { return result == GHOSTTY_SUCCESS; }

uint32_t Argb(GhosttyColorRgb c) {
  return 0xFF000000u | static_cast<uint32_t>(c.r) << 16 | static_cast<uint32_t>(c.g) << 8 | c.b;
}

GhosttyColorRgb Rgb(jint argb) {
  const auto v = static_cast<uint32_t>(argb);
  return {static_cast<uint8_t>(v >> 16), static_cast<uint8_t>(v >> 8), static_cast<uint8_t>(v)};
}

GhosttyColorRgb Mix(GhosttyColorRgb a, GhosttyColorRgb b, int percent) {
  const auto mix = [percent](int x, int y) { return static_cast<uint8_t>((x * percent + y * (100 - percent)) / 100); };
  return {mix(a.r, b.r), mix(a.g, b.g), mix(a.b, b.b)};
}

void OnWrite(GhosttyTerminal, void* user, const uint8_t* data, size_t length) {
  auto* session = static_cast<Session*>(user);
  session->replies.insert(session->replies.end(), data, data + length);
}

void OnHold(GhosttyTerminal, void* user, bool held) { static_cast<Session*>(user)->held = held; }

bool OnScheme(GhosttyTerminal, void* user, GhosttyColorScheme* scheme) {
  *scheme = static_cast<Session*>(user)->dark ? GHOSTTY_COLOR_SCHEME_DARK : GHOSTTY_COLOR_SCHEME_LIGHT;
  return true;
}

bool OnSize(GhosttyTerminal terminal, void* user, GhosttySizeReportSize* size) {
  auto* session = static_cast<Session*>(user);
  uint16_t cols = 0;
  uint16_t rows = 0;
  if (!Ok(ghostty_terminal_get(terminal, GHOSTTY_TERMINAL_DATA_COLS, &cols)) ||
      !Ok(ghostty_terminal_get(terminal, GHOSTTY_TERMINAL_DATA_ROWS, &rows))) {
    return false;
  }
  size->columns = cols;
  size->rows = rows;
  size->cell_width = session->cell_width;
  size->cell_height = session->cell_height;
  return true;
}

void Free(Session* session) {
  if (session == nullptr) return;
  ghostty_tracked_grid_ref_free(session->anchor_start);
  ghostty_tracked_grid_ref_free(session->anchor_end);
  ghostty_mouse_event_free(session->mouse_event);
  ghostty_mouse_encoder_free(session->mouse);
  ghostty_render_state_row_cells_free(session->cells);
  ghostty_render_state_row_iterator_free(session->rows);
  ghostty_render_state_free(session->render);
  ghostty_terminal_free(session->terminal);
  delete session;
}

jbyteArray Bytes(JNIEnv* env, const uint8_t* data, size_t length) {
  if (length == 0) return nullptr;
  jbyteArray out = env->NewByteArray(static_cast<jsize>(length));
  if (out != nullptr) env->SetByteArrayRegion(out, 0, static_cast<jsize>(length), reinterpret_cast<const jbyte*>(data));
  return out;
}

jbyteArray TakeReplies(JNIEnv* env, Session* session) {
  jbyteArray out = Bytes(env, session->replies.data(), session->replies.size());
  session->replies.clear();
  return out;
}

bool ModeOn(Session* session, GhosttyMode mode) {
  GhosttyTerminalModeConfig config{};
  config.mode = mode;
  return Ok(ghostty_terminal_get(session->terminal, GHOSTTY_TERMINAL_DATA_MODE, &config)) && config.value;
}

GhosttyTerminalScrollbar Scrollbar(Session* session) {
  GhosttyTerminalScrollbar bar{};
  ghostty_terminal_get(session->terminal, GHOSTTY_TERMINAL_DATA_SCROLLBAR, &bar);
  return bar;
}

GhosttyPoint ViewportPoint(Session* session, jint x, jint y) {
  uint16_t cols = 1;
  uint16_t rows = 1;
  ghostty_terminal_get(session->terminal, GHOSTTY_TERMINAL_DATA_COLS, &cols);
  ghostty_terminal_get(session->terminal, GHOSTTY_TERMINAL_DATA_ROWS, &rows);
  GhosttyPoint point{};
  point.tag = GHOSTTY_POINT_TAG_VIEWPORT;
  point.value.coordinate.x = static_cast<uint16_t>(std::clamp<int>(x, 0, cols - 1));
  point.value.coordinate.y = static_cast<uint32_t>(std::clamp<int>(y, 0, rows - 1));
  return point;
}

bool ScreenPoint(Session* session, const GhosttyGridRef& ref, GhosttyPointCoordinate* out) {
  return Ok(ghostty_terminal_point_from_grid_ref(session->terminal, &ref, GHOSTTY_POINT_TAG_SCREEN, out));
}

bool Before(const GhosttyPointCoordinate& a, const GhosttyPointCoordinate& b) {
  return a.y != b.y ? a.y < b.y : a.x < b.x;
}

/// The current selection with its start above its end.
bool Selection(Session* session, GhosttySelection* out) {
  GhosttySelection current{};
  if (!Ok(ghostty_terminal_get(session->terminal, GHOSTTY_TERMINAL_DATA_SELECTION, &current))) return false;
  return Ok(ghostty_terminal_selection_ordered(session->terminal, &current, GHOSTTY_SELECTION_ORDER_FORWARD, out));
}

bool Track(Session* session, GhosttyTrackedGridRef* slot, const GhosttyGridRef& ref) {
  GhosttyPoint point{};
  point.tag = GHOSTTY_POINT_TAG_SCREEN;
  if (!ScreenPoint(session, ref, &point.value.coordinate)) return false;
  ghostty_tracked_grid_ref_free(*slot);
  *slot = nullptr;
  return Ok(ghostty_terminal_grid_ref_track(session->terminal, point, slot));
}

bool Select(Session* session, const GhosttySelection& selection) {
  return Ok(ghostty_terminal_set(session->terminal, GHOSTTY_TERMINAL_OPT_SELECTION, &selection));
}

struct Palette {
  GhosttyColorRgb foreground;
  GhosttyColorRgb background;
  const GhosttyColorRgb* colors;
};

GhosttyColorRgb Resolve(const GhosttyStyleColor& color, const Palette& palette, GhosttyColorRgb otherwise) {
  switch (color.tag) {
    case GHOSTTY_STYLE_COLOR_PALETTE: return palette.colors[color.value.palette];
    case GHOSTTY_STYLE_COLOR_RGB: return color.value.rgb;
    default: return otherwise;
  }
}

/// Words a frame is written into, always with room left for what is written next.
struct Frame {
  int32_t* words;
  size_t capacity;
  size_t clusters;
};

void WriteCell(Session* session, GhosttyCell raw, const Palette& palette, Frame* frame, int32_t* out) {
  std::memset(out, 0, kCellWords * sizeof(int32_t));
  GhosttyCellWide wide = GHOSTTY_CELL_WIDE_NARROW;
  ghostty_cell_get(raw, GHOSTTY_CELL_DATA_WIDE, &wide);
  uint32_t flags = wide == GHOSTTY_CELL_WIDE_WIDE ? kWide : 0;
  if (wide == GHOSTTY_CELL_WIDE_SPACER_TAIL || wide == GHOSTTY_CELL_WIDE_SPACER_HEAD) flags |= kSkip;

  bool styled = false;
  ghostty_cell_get(raw, GHOSTTY_CELL_DATA_HAS_STYLING, &styled);
  GhosttyStyle style{};
  if (styled) ghostty_render_state_row_cells_get(session->cells, GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_STYLE, &style);

  GhosttyColorRgb foreground = Resolve(style.fg_color, palette, palette.foreground);
  GhosttyColorRgb background = palette.background;
  bool filled = Ok(ghostty_render_state_row_cells_get(session->cells, GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_BG_COLOR, &background));
  if (!filled) background = palette.background;
  if (style.flags & GHOSTTY_STYLE_FLAG_INVERSE) {
    std::swap(foreground, background);
    filled = true;
  }
  if (style.flags & GHOSTTY_STYLE_FLAG_FAINT) foreground = Mix(foreground, background, 55);
  if (style.flags & GHOSTTY_STYLE_FLAG_BOLD) flags |= kBold;
  if (style.flags & GHOSTTY_STYLE_FLAG_ITALIC) flags |= kItalic;
  if (style.flags & GHOSTTY_STYLE_FLAG_STRIKETHROUGH) flags |= kStrike;
  if (style.flags & GHOSTTY_STYLE_FLAG_OVERLINE) flags |= kOverline;
  if (style.flags & GHOSTTY_STYLE_FLAG_INVISIBLE) flags |= kHidden;
  if (style.flags & GHOSTTY_STYLE_FLAG_BLINK) flags |= kBlink;
  const int underline = GHOSTTY_STYLE_UNDERLINE(style);
  flags |= static_cast<uint32_t>(underline) << kUnderlineShift;
  bool link = false;
  ghostty_cell_get(raw, GHOSTTY_CELL_DATA_HAS_HYPERLINK, &link);
  if (link) flags |= kLink;

  uint32_t text = 0;
  GhosttyCellContentTag content = GHOSTTY_CELL_CONTENT_CODEPOINT;
  ghostty_cell_get(raw, GHOSTTY_CELL_DATA_CONTENT_TAG, &content);
  if (content == GHOSTTY_CELL_CONTENT_CODEPOINT || content == GHOSTTY_CELL_CONTENT_CODEPOINT_GRAPHEME) {
    ghostty_cell_get(raw, GHOSTTY_CELL_DATA_CODEPOINT, &text);
  }
  out[0] = static_cast<int32_t>(text);
  if (content == GHOSTTY_CELL_CONTENT_CODEPOINT_GRAPHEME) {
    // Letters built from several code points are kept after the rows, and the cell points at them.
    uint32_t points[16];
    GhosttyCodepointBuffer buffer = {points, 16, 0};
    const auto result = ghostty_render_state_row_cells_get(session->cells, GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_GRAPHEMES_BUF, &buffer);
    const size_t count = std::min<size_t>(buffer.len, 16);
    if ((Ok(result) || result == GHOSTTY_OUT_OF_SPACE) && count > 1 && frame->clusters + count + 1 <= frame->capacity) {
      out[0] = -static_cast<int32_t>(frame->clusters);
      frame->words[frame->clusters++] = static_cast<int32_t>(count);
      for (size_t i = 0; i < count; ++i) frame->words[frame->clusters++] = static_cast<int32_t>(points[i]);
    }
  }
  out[1] = static_cast<int32_t>(Argb(foreground));
  out[2] = filled ? static_cast<int32_t>(Argb(background)) : 0;
  out[3] = static_cast<int32_t>(flags);
  if (underline != 0) out[4] = static_cast<int32_t>(Argb(Resolve(style.underline_color, palette, foreground)));
}

uint64_t Hash(uint64_t hash, uint32_t word) {
  hash = (hash ^ word) * 0x9E3779B97F4A7C15ull;
  return hash ^ (hash >> 29);
}

/// Fingerprints what a row looks like. Offsets of letter clusters move between frames, so their text counts instead.
uint64_t Fingerprint(const Frame& frame, const int32_t* cells, int cols, int flags) {
  uint64_t hash = Hash(0x243F6A8885A308D3ull, static_cast<uint32_t>(cols << 4 | flags));
  for (int x = 0; x < cols; ++x, cells += kCellWords) {
    if (cells[0] >= 0) {
      hash = Hash(hash, static_cast<uint32_t>(cells[0]));
    } else {
      const int32_t* cluster = frame.words - cells[0];
      for (int i = 0; i <= cluster[0]; ++i) hash = Hash(hash, static_cast<uint32_t>(cluster[i]));
    }
    for (int i = 1; i < kCellWords; ++i) hash = Hash(hash, static_cast<uint32_t>(cells[i]));
  }
  return hash;
}

}  // namespace

#define VITA(name) Java_dev_mako_vita_code_live_terminal_Ghostty_##name

extern "C" {

JNIEXPORT jlong JNICALL VITA(create)(JNIEnv*, jclass, jint cols, jint rows) {
  auto* session = new Session();
  const size_t scrollback = kScrollbackBytes;
  const uint64_t images = 0;
  const GhosttyRenderStateOverscan overscan = {kOverscan, kOverscan};
  if (!Ok(ghostty_terminal_new(nullptr, &session->terminal, static_cast<uint16_t>(cols), static_cast<uint16_t>(rows))) ||
      !Ok(ghostty_render_state_new(nullptr, &session->render)) ||
      !Ok(ghostty_render_state_row_iterator_new(nullptr, &session->rows)) ||
      !Ok(ghostty_render_state_row_cells_new(nullptr, &session->cells)) ||
      !Ok(ghostty_render_state_set(session->render, GHOSTTY_RENDER_STATE_OPT_OVERSCAN, &overscan)) ||
      !Ok(ghostty_mouse_encoder_new(nullptr, &session->mouse)) ||
      !Ok(ghostty_mouse_event_new(nullptr, &session->mouse_event))) {
    Free(session);
    return 0;
  }
  GhosttyTerminal terminal = session->terminal;
  ghostty_terminal_set(terminal, GHOSTTY_TERMINAL_OPT_SCROLLBACK_MAX_BYTES, &scrollback);
  ghostty_terminal_set(terminal, GHOSTTY_TERMINAL_OPT_KITTY_IMAGE_STORAGE_LIMIT, &images);
  ghostty_terminal_set(terminal, GHOSTTY_TERMINAL_OPT_USERDATA, session);
  ghostty_terminal_set(terminal, GHOSTTY_TERMINAL_OPT_WRITE_PTY, reinterpret_cast<const void*>(OnWrite));
  ghostty_terminal_set(terminal, GHOSTTY_TERMINAL_OPT_RENDER_HOLD, reinterpret_cast<const void*>(OnHold));
  ghostty_terminal_set(terminal, GHOSTTY_TERMINAL_OPT_COLOR_SCHEME, reinterpret_cast<const void*>(OnScheme));
  ghostty_terminal_set(terminal, GHOSTTY_TERMINAL_OPT_SIZE, reinterpret_cast<const void*>(OnSize));
  return static_cast<jlong>(reinterpret_cast<intptr_t>(session));
}

JNIEXPORT void JNICALL VITA(destroy)(JNIEnv*, jclass, jlong handle) { Free(From(handle)); }

JNIEXPORT void JNICALL VITA(theme)(JNIEnv* env, jclass, jlong handle, jint foreground, jint background, jint cursor, jintArray palette, jboolean dark) {
  auto* session = From(handle);
  session->dark = dark;
  const GhosttyColorRgb fg = Rgb(foreground);
  const GhosttyColorRgb bg = Rgb(background);
  const GhosttyColorRgb cur = Rgb(cursor);
  ghostty_terminal_set(session->terminal, GHOSTTY_TERMINAL_OPT_COLOR_FOREGROUND, &fg);
  ghostty_terminal_set(session->terminal, GHOSTTY_TERMINAL_OPT_COLOR_BACKGROUND, &bg);
  ghostty_terminal_set(session->terminal, GHOSTTY_TERMINAL_OPT_COLOR_CURSOR, &cur);
  GhosttyColorRgb colors[256];
  if (!Ok(ghostty_terminal_get(session->terminal, GHOSTTY_TERMINAL_DATA_COLOR_PALETTE_DEFAULT, colors))) return;
  jint named[16];
  const jsize count = std::min<jsize>(env->GetArrayLength(palette), 16);
  env->GetIntArrayRegion(palette, 0, count, named);
  for (jsize i = 0; i < count; ++i) colors[i] = Rgb(named[i]);
  ghostty_terminal_set(session->terminal, GHOSTTY_TERMINAL_OPT_COLOR_PALETTE, colors);
}

/// Takes output, and returns what the terminal answers to any question in it.
JNIEXPORT jbyteArray JNICALL VITA(feed)(JNIEnv* env, jclass, jlong handle, jbyteArray data, jint from, jint length) {
  auto* session = From(handle);
  session->input.resize(static_cast<size_t>(length));
  env->GetByteArrayRegion(data, from, length, reinterpret_cast<jbyte*>(session->input.data()));
  if (env->ExceptionCheck()) return nullptr;
  ghostty_terminal_vt_write(session->terminal, session->input.data(), session->input.size());
  return TakeReplies(env, session);
}

JNIEXPORT jbyteArray JNICALL VITA(resize)(JNIEnv* env, jclass, jlong handle, jint cols, jint rows, jint cell_width, jint cell_height) {
  auto* session = From(handle);
  session->cell_width = static_cast<uint32_t>(std::max(cell_width, 1));
  session->cell_height = static_cast<uint32_t>(std::max(cell_height, 1));
  ghostty_terminal_resize(session->terminal, static_cast<uint16_t>(cols), static_cast<uint16_t>(rows), session->cell_width, session->cell_height);
  return TakeReplies(env, session);
}

JNIEXPORT void JNICALL VITA(reset)(JNIEnv*, jclass, jlong handle) {
  auto* session = From(handle);
  ghostty_terminal_reset(session->terminal);
  session->replies.clear();
  session->held = false;
}

/// Moves the view by rows, up when negative, and returns how far it could go.
JNIEXPORT jint JNICALL VITA(scroll)(JNIEnv*, jclass, jlong handle, jint rows) {
  auto* session = From(handle);
  const auto before = Scrollbar(session);
  GhosttyTerminalScrollViewport move{};
  move.tag = GHOSTTY_TERMINAL_SCROLL_VIEWPORT_DELTA;
  move.value.delta = rows;
  ghostty_terminal_scroll_viewport(session->terminal, move);
  return static_cast<jint>(static_cast<int64_t>(Scrollbar(session).offset) - static_cast<int64_t>(before.offset));
}

JNIEXPORT void JNICALL VITA(scrollToEnd)(JNIEnv*, jclass, jlong handle) {
  GhosttyTerminalScrollViewport move{};
  move.tag = GHOSTTY_TERMINAL_SCROLL_VIEWPORT_BOTTOM;
  ghostty_terminal_scroll_viewport(From(handle)->terminal, move);
}

/// Writes the visible rows into a direct buffer. A negative result is the number of words it needs instead.
JNIEXPORT jint JNICALL VITA(frame)(JNIEnv* env, jclass, jlong handle, jobject target) {
  auto* session = From(handle);
  auto* words = static_cast<int32_t*>(env->GetDirectBufferAddress(target));
  const auto capacity = static_cast<size_t>(env->GetDirectBufferCapacity(target)) / sizeof(int32_t);
  if (words == nullptr || !Ok(ghostty_render_state_update(session->render, session->terminal))) return 0;

  uint16_t cols = 0;
  uint16_t rows = 0;
  GhosttyRenderStateOverscan overscan{};
  ghostty_render_state_get(session->render, GHOSTTY_RENDER_STATE_DATA_COLS, &cols);
  ghostty_render_state_get(session->render, GHOSTTY_RENDER_STATE_DATA_ROWS, &rows);
  ghostty_render_state_get(session->render, GHOSTTY_RENDER_STATE_DATA_OVERSCAN, &overscan);
  const size_t row_count = static_cast<size_t>(rows) + overscan.above + overscan.below;
  const size_t cells_at = kHeaderWords + row_count * kRowWords;
  const size_t clusters_at = cells_at + row_count * cols * kCellWords;
  const size_t wanted = clusters_at + 4096;
  if (capacity < wanted) return -static_cast<jint>(wanted);

  auto colors = GHOSTTY_INIT_SIZED(GhosttyRenderStateColors);
  auto cursor = GHOSTTY_INIT_SIZED(GhosttyRenderStateCursor);
  ghostty_render_state_get(session->render, GHOSTTY_RENDER_STATE_DATA_COLORS, &colors);
  ghostty_render_state_get(session->render, GHOSTTY_RENDER_STATE_DATA_CURSOR, &cursor);
  const Palette palette = {colors.foreground, colors.background, colors.palette};
  Frame frame = {words, capacity, clusters_at};

  if (!Ok(ghostty_render_state_get(session->render, GHOSTTY_RENDER_STATE_DATA_ROW_ITERATOR, &session->rows))) return 0;
  bool more = true;
  for (size_t index = 0; index < row_count; ++index) {
    int32_t* cells = words + cells_at + index * cols * kCellWords;
    std::memset(cells, 0, static_cast<size_t>(cols) * kCellWords * sizeof(int32_t));
    GhosttyRow raw_row = 0;
    bool wraps = false;
    more = more && ghostty_render_state_row_iterator_next(session->rows);
    if (more && Ok(ghostty_render_state_row_get(session->rows, GHOSTTY_RENDER_STATE_ROW_DATA_RAW, &raw_row))) {
      ghostty_row_get(raw_row, GHOSTTY_ROW_DATA_WRAP, &wraps);
    }
    if (more && Ok(ghostty_render_state_row_get(session->rows, GHOSTTY_RENDER_STATE_ROW_DATA_CELLS, &session->cells))) {
      for (int x = 0; x < cols && ghostty_render_state_row_cells_next(session->cells); ++x) {
        GhosttyCell raw = 0;
        if (!Ok(ghostty_render_state_row_cells_get(session->cells, GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_RAW, &raw))) continue;
        WriteCell(session, raw, palette, &frame, cells + x * kCellWords);
      }
    }
    const uint64_t hash = Fingerprint(frame, cells, cols, wraps ? kRowWraps : 0);
    int32_t* row = words + kHeaderWords + index * kRowWords;
    row[0] = static_cast<int32_t>(hash);
    row[1] = static_cast<int32_t>(hash >> 32);
    row[2] = wraps ? kRowWraps : 0;
  }

  const auto bar = Scrollbar(session);
  bool mouse = false;
  bool at_bottom = true;
  GhosttyTerminalScreen screen = GHOSTTY_TERMINAL_SCREEN_PRIMARY;
  ghostty_terminal_get(session->terminal, GHOSTTY_TERMINAL_DATA_MOUSE_TRACKING, &mouse);
  ghostty_terminal_get(session->terminal, GHOSTTY_TERMINAL_DATA_ACTIVE_SCREEN, &screen);
  ghostty_terminal_get(session->terminal, GHOSTTY_TERMINAL_DATA_VIEWPORT_ACTIVE, &at_bottom);

  words[kCols] = cols;
  words[kRows] = rows;
  words[kRowCount] = static_cast<int32_t>(row_count);
  words[kFirstRow] = -static_cast<int32_t>(overscan.above);
  words[kCursorX] = cursor.viewport_has_value ? cursor.viewport_x - (cursor.wide_tail ? 1 : 0) : -1;
  words[kCursorY] = cursor.viewport_has_value ? cursor.viewport_y : -1;
  words[kCursorFlags] = (cursor.viewport_has_value && cursor.visible ? 1 : 0) | (cursor.blinking ? 2 : 0) | (cursor.password_input ? 4 : 0);
  words[kCursorStyle] = cursor.visual_style;
  words[kForeground] = static_cast<int32_t>(Argb(colors.foreground));
  words[kBackground] = static_cast<int32_t>(Argb(colors.background));
  words[kCursorColor] = static_cast<int32_t>(Argb(colors.cursor_has_value ? colors.cursor : colors.foreground));
  words[kRowsAbove] = static_cast<int32_t>(bar.offset);
  words[kRowsBelow] = static_cast<int32_t>(bar.total > bar.offset + bar.len ? bar.total - bar.offset - bar.len : 0);
  words[kModes] = (ModeOn(session, GHOSTTY_MODE_BRACKETED_PASTE) ? kPasteMarkers : 0) |
                  (screen == GHOSTTY_TERMINAL_SCREEN_ALTERNATE ? kAlternate : 0) | (mouse ? kMouse : 0) |
                  (ModeOn(session, GHOSTTY_MODE_MOUSE_ALTERNATE_SCROLL) ? kAlternateScroll : 0) |
                  (session->held ? kHeld : 0) | (at_bottom ? kAtBottom : 0);
  words[kSelected] = 0;
  GhosttySelection selection{};
  GhosttyPointCoordinate start{};
  GhosttyPointCoordinate end{};
  if (Selection(session, &selection) && ScreenPoint(session, selection.start, &start) && ScreenPoint(session, selection.end, &end)) {
    const auto top = static_cast<int64_t>(bar.offset);
    words[kSelected] = 1;
    words[kSelectStartX] = start.x;
    words[kSelectStartY] = static_cast<int32_t>(static_cast<int64_t>(start.y) - top);
    words[kSelectEndX] = end.x;
    words[kSelectEndY] = static_cast<int32_t>(static_cast<int64_t>(end.y) - top);
  }
  ghostty_render_state_clean(session->render);
  return static_cast<jint>(frame.clusters);
}

/// Whether the program asked for the screen to stay as it is until it has finished changing it.
JNIEXPORT jboolean JNICALL VITA(held)(JNIEnv*, jclass, jlong handle) { return From(handle)->held; }

JNIEXPORT jboolean JNICALL VITA(wantsPasteMarkers)(JNIEnv*, jclass, jlong handle) {
  return ModeOn(From(handle), GHOSTTY_MODE_BRACKETED_PASTE);
}

/// Selects the word at a visible cell, which later drags never let go of.
JNIEXPORT jboolean JNICALL VITA(selectWord)(JNIEnv*, jclass, jlong handle, jint x, jint y) {
  auto* session = From(handle);
  auto options = GHOSTTY_INIT_SIZED(GhosttyTerminalSelectWordOptions);
  GhosttySelection word{};
  GhosttySelection ordered{};
  if (!Ok(ghostty_terminal_grid_ref(session->terminal, ViewportPoint(session, x, y), &options.ref)) ||
      !Ok(ghostty_terminal_select_word(session->terminal, &options, &word)) ||
      !Ok(ghostty_terminal_selection_ordered(session->terminal, &word, GHOSTTY_SELECTION_ORDER_FORWARD, &ordered))) {
    return JNI_FALSE;
  }
  return Track(session, &session->anchor_start, ordered.start) && Track(session, &session->anchor_end, ordered.end) && Select(session, ordered);
}

/// Takes hold of one end of the selection. The other end becomes the part that stays.
JNIEXPORT jboolean JNICALL VITA(holdHandle)(JNIEnv*, jclass, jlong handle, jboolean start) {
  auto* session = From(handle);
  GhosttySelection selection{};
  if (!Selection(session, &selection)) return JNI_FALSE;
  const GhosttyGridRef& kept = start ? selection.end : selection.start;
  return Track(session, &session->anchor_start, kept) && Track(session, &session->anchor_end, kept);
}

JNIEXPORT jboolean JNICALL VITA(extendTo)(JNIEnv*, jclass, jlong handle, jint x, jint y) {
  auto* session = From(handle);
  GhosttySelection next{};
  GhosttyGridRef target{};
  GhosttyPointCoordinate start{};
  GhosttyPointCoordinate end{};
  GhosttyPointCoordinate at{};
  if (session->anchor_start == nullptr || session->anchor_end == nullptr ||
      !Ok(ghostty_tracked_grid_ref_snapshot(session->anchor_start, &next.start)) ||
      !Ok(ghostty_tracked_grid_ref_snapshot(session->anchor_end, &next.end)) ||
      !Ok(ghostty_terminal_grid_ref(session->terminal, ViewportPoint(session, x, y), &target)) ||
      !ScreenPoint(session, next.start, &start) || !ScreenPoint(session, next.end, &end) || !ScreenPoint(session, target, &at)) {
    return JNI_FALSE;
  }
  if (Before(at, start)) next.start = target;
  if (Before(end, at)) next.end = target;
  return Select(session, next);
}

JNIEXPORT jboolean JNICALL VITA(selectAll)(JNIEnv*, jclass, jlong handle) {
  auto* session = From(handle);
  GhosttySelection all{};
  return Ok(ghostty_terminal_select_all(session->terminal, &all)) && Select(session, all);
}

JNIEXPORT void JNICALL VITA(clearSelection)(JNIEnv*, jclass, jlong handle) {
  ghostty_terminal_set(From(handle)->terminal, GHOSTTY_TERMINAL_OPT_SELECTION, nullptr);
}

/// The selected text, with lines the terminal wrapped joined again.
JNIEXPORT jbyteArray JNICALL VITA(selectedText)(JNIEnv* env, jclass, jlong handle) {
  auto* session = From(handle);
  GhosttySelection selection{};
  GhosttyFormatter formatter = nullptr;
  if (!Selection(session, &selection) || !Ok(ghostty_formatter_terminal_new(nullptr, &formatter, session->terminal))) return nullptr;
  const bool yes = true;
  ghostty_formatter_set(formatter, GHOSTTY_FORMATTER_OPT_UNWRAP, &yes);
  ghostty_formatter_set(formatter, GHOSTTY_FORMATTER_OPT_TRIM, &yes);
  ghostty_formatter_set(formatter, GHOSTTY_FORMATTER_OPT_SELECTION, &selection);
  uint8_t* text = nullptr;
  size_t length = 0;
  jbyteArray out = nullptr;
  if (Ok(ghostty_formatter_format_alloc(formatter, nullptr, &text, &length))) {
    out = Bytes(env, text, length);
    if (text != nullptr) ghostty_free(nullptr, text, length);
  }
  ghostty_formatter_free(formatter);
  return out;
}

/// The address a program attached to a visible cell.
JNIEXPORT jbyteArray JNICALL VITA(linkAt)(JNIEnv* env, jclass, jlong handle, jint x, jint y) {
  auto* session = From(handle);
  GhosttyGridRef ref{};
  if (!Ok(ghostty_terminal_grid_ref(session->terminal, ViewportPoint(session, x, y), &ref))) return nullptr;
  size_t length = 0;
  uint8_t uri[2048];
  if (!Ok(ghostty_grid_ref_hyperlink_uri(&ref, uri, sizeof(uri), &length))) return nullptr;
  return Bytes(env, uri, length);
}

/// What a click or a turn of the wheel sends to a program that follows the mouse.
JNIEXPORT jbyteArray JNICALL VITA(mouse)(JNIEnv* env, jclass, jlong handle, jint button, jboolean release, jint x, jint y) {
  auto* session = From(handle);
  uint16_t cols = 1;
  uint16_t rows = 1;
  ghostty_terminal_get(session->terminal, GHOSTTY_TERMINAL_DATA_COLS, &cols);
  ghostty_terminal_get(session->terminal, GHOSTTY_TERMINAL_DATA_ROWS, &rows);
  auto size = GHOSTTY_INIT_SIZED(GhosttyMouseEncoderSize);
  size.cell_width = session->cell_width;
  size.cell_height = session->cell_height;
  size.screen_width = cols * session->cell_width;
  size.screen_height = rows * session->cell_height;
  if (!Ok(ghostty_mouse_encoder_set_from_terminal(session->mouse, session->terminal)) ||
      !Ok(ghostty_mouse_encoder_set(session->mouse, GHOSTTY_MOUSE_ENCODER_OPT_SIZE, &size))) {
    return nullptr;
  }
  ghostty_mouse_event_set_action(session->mouse_event, release ? GHOSTTY_MOUSE_ACTION_RELEASE : GHOSTTY_MOUSE_ACTION_PRESS);
  ghostty_mouse_event_set_button(session->mouse_event, static_cast<GhosttyMouseButton>(button));
  ghostty_mouse_event_set_position(session->mouse_event, {static_cast<float>(x), static_cast<float>(y)});
  uint8_t bytes[64];
  size_t length = 0;
  if (!Ok(ghostty_mouse_encoder_encode(session->mouse, session->mouse_event, bytes, sizeof(bytes), &length))) return nullptr;
  return Bytes(env, bytes, length);
}

}  // extern "C"
