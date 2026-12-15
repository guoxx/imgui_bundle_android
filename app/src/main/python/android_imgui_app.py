import math
import sys
import time
from typing import Optional, Tuple

import imgui_bundle
from imgui_bundle import IM_COL32, imgui

_ctx = None
_gl_initialized = False
_width = 1080
_height = 1920
_density = 2.0
_applied_scale = 0.0
_frame_count = 0
_click_count = 0
_button_rect: Optional[Tuple[float, float, float, float]] = None
_last_frame_time: Optional[float] = None
_start_time = time.monotonic()

_wave_frequency = 2.5
_wave_amplitude = 0.75


def _shutdown_existing_context() -> None:
    global _ctx, _gl_initialized
    if _gl_initialized:
        try:
            imgui.backends.opengl3_shutdown()
        except Exception:
            pass
        _gl_initialized = False
    if _ctx is not None:
        try:
            imgui.destroy_context(_ctx)
        except Exception:
            pass
        _ctx = None


def init_gl() -> bool:
    """Create the ImGui context and initialize the OpenGL ES 3.0 backend."""
    global _ctx, _gl_initialized, _applied_scale, _frame_count, _click_count
    global _button_rect, _last_frame_time, _start_time

    _shutdown_existing_context()

    _ctx = imgui.create_context()
    imgui.set_current_context(_ctx)

    io = imgui.get_io()
    io.set_ini_filename(None)
    io.display_size = (float(_width), float(_height))
    io.display_framebuffer_scale = (1.0, 1.0)

    imgui.style_colors_dark()

    if not imgui.backends.opengl3_init("#version 300 es"):
        raise RuntimeError("imgui.backends.opengl3_init('#version 300 es') returned False")

    _gl_initialized = True
    _applied_scale = 0.0
    _frame_count = 0
    _click_count = 0
    _button_rect = None
    now = time.monotonic()
    _start_time = now
    _last_frame_time = now
    return True


def resize(width: int, height: int, density: float) -> None:
    """Update viewport size and apply mobile DPI scaling when the surface changes."""
    global _width, _height, _density, _applied_scale

    _width = max(1, int(width))
    _height = max(1, int(height))
    _density = max(1.0, float(density))

    if _ctx is None:
        return
    imgui.set_current_context(_ctx)

    io = imgui.get_io()
    io.display_size = (float(_width), float(_height))
    io.display_framebuffer_scale = (1.0, 1.0)

    max_scale_for_width = max(1.0, float(_width) / 280.0)
    target_scale = max(1.0, min(_density, max_scale_for_width, 3.5))
    if abs(target_scale - _applied_scale) > 0.01:
        style = imgui.get_style()
        factor = target_scale / _applied_scale if _applied_scale > 0.0 else target_scale
        style.scale_all_sizes(factor)
        style.font_scale_dpi = target_scale
        _applied_scale = target_scale


def on_touch(action: str, x: float, y: float) -> None:
    """Forward Android MotionEvent touch actions into Dear ImGui IO on the GL thread."""
    if not _gl_initialized or _ctx is None:
        return
    imgui.set_current_context(_ctx)
    io = imgui.get_io()
    io.add_mouse_source_event(imgui.MouseSource.touch_screen)

    fx = float(x)
    fy = float(y)
    if action == "down":
        io.add_mouse_pos_event(fx, fy)
        io.add_mouse_button_event(0, True)
    elif action == "move":
        io.add_mouse_pos_event(fx, fy)
    elif action == "up":
        io.add_mouse_pos_event(fx, fy)
        io.add_mouse_button_event(0, False)
    elif action == "cancel":
        io.add_mouse_button_event(0, False)
        io.add_mouse_pos_event(-imgui.FLT_MAX, -imgui.FLT_MAX)


def _draw_animated_waveform(phase: float) -> None:
    avail = imgui.get_content_region_avail()
    plot_w = max(120.0, float(avail.x))
    plot_h = max(140.0, min(float(avail.y) - 8.0, float(_height) * 0.45))
    origin = imgui.get_cursor_screen_pos()
    p_min = (float(origin.x), float(origin.y))
    p_max = (float(origin.x) + plot_w, float(origin.y) + plot_h)

    draw_list = imgui.get_window_draw_list()
    draw_list.add_rect_filled(p_min, p_max, IM_COL32(20, 26, 36, 255), 8.0)

    mid_y = p_min[1] + plot_h * 0.5
    draw_list.add_line((p_min[0], mid_y), (p_max[0], mid_y), IM_COL32(60, 74, 96, 220), 1.5)
    for frac in (0.25, 0.5, 0.75):
        gx = p_min[0] + plot_w * frac
        draw_list.add_line((gx, p_min[1]), (gx, p_max[1]), IM_COL32(50, 62, 82, 160), 1.0)

    sample_count = 96
    usable_h = plot_h * 0.40 * _wave_amplitude
    sine_pts = []
    cosine_pts = []
    for i in range(sample_count):
        t = float(i) / float(sample_count - 1)
        px = p_min[0] + t * plot_w
        angle = t * math.tau * _wave_frequency + phase
        sy = mid_y - math.sin(angle) * usable_h
        cy = mid_y - math.cos(angle * 0.75) * usable_h * 0.7
        sine_pts.append((px, sy))
        cosine_pts.append((px, cy))

    line_thickness = max(2.5, 2.0 * _density)
    draw_list.add_polyline(
        sine_pts,
        IM_COL32(76, 201, 240, 255),
        line_thickness,
        imgui.ImDrawFlags_.none,
    )
    draw_list.add_polyline(
        cosine_pts,
        IM_COL32(247, 157, 101, 255),
        line_thickness * 0.85,
        imgui.ImDrawFlags_.none,
    )
    draw_list.add_rect(p_min, p_max, IM_COL32(95, 130, 175, 255), 8.0, 2.0)

    imgui.dummy((plot_w, plot_h))


def draw_frame() -> int:
    """Render one Dear ImGui frame over OpenGL ES 3.0 and return the frame counter."""
    global _frame_count, _click_count, _button_rect, _last_frame_time
    global _wave_frequency, _wave_amplitude

    if not _gl_initialized or _ctx is None:
        return _frame_count

    imgui.set_current_context(_ctx)
    io = imgui.get_io()
    now = time.monotonic()
    dt = (now - _last_frame_time) if _last_frame_time is not None else (1.0 / 60.0)
    _last_frame_time = now
    io.delta_time = max(1e-4, min(dt, 0.25))

    imgui.backends.opengl3_new_frame()
    imgui.new_frame()

    imgui.set_next_window_pos((0.0, 0.0), imgui.Cond_.always)
    imgui.set_next_window_size((float(_width), float(_height)), imgui.Cond_.always)
    window_flags = (
        imgui.WindowFlags_.no_resize
        | imgui.WindowFlags_.no_move
        | imgui.WindowFlags_.no_collapse
        | imgui.WindowFlags_.no_saved_settings
    )

    expanded, _ = imgui.begin("ImGui Bundle on Android", None, window_flags)
    if expanded:
        py_ver = f"{sys.version_info.major}.{sys.version_info.minor}.{sys.version_info.micro}"
        submodules = getattr(imgui_bundle, "__bundle_submodules_available__", ())
        imgui.text(f"imgui_bundle v{imgui_bundle.__version__}")
        imgui.text(f"Python {py_ver} ({sys.platform})")
        imgui.text(f"Submodules: {len(submodules)} | Frame #{_frame_count + 1}")
        imgui.text(f"Viewport: {_width}x{_height} (density {_density:.2f})")
        imgui.separator()
        imgui.spacing()

        avail = imgui.get_content_region_avail()
        btn_width = max(160.0, float(avail.x))
        btn_height = max(72.0, 56.0 * _density)
        if imgui.button("Increment Counter", (btn_width, btn_height)):
            _click_count += 1

        r_min = imgui.get_item_rect_min()
        r_max = imgui.get_item_rect_max()
        _button_rect = (float(r_min.x), float(r_min.y), float(r_max.x), float(r_max.y))

        imgui.spacing()
        imgui.text(f"Clicks: {_click_count}")
        imgui.separator()
        imgui.spacing()

        imgui.push_item_width(max(100.0, float(avail.x) * 0.60))
        _, _wave_frequency = imgui.slider_float(
            "Frequency", _wave_frequency, 0.5, 6.0, "%.2f"
        )
        _, _wave_amplitude = imgui.slider_float(
            "Amplitude", _wave_amplitude, 0.2, 1.0, "%.2f"
        )
        imgui.pop_item_width()
        imgui.spacing()
        imgui.text("Pure-ImGui GLES3 Waveform")
        _draw_animated_waveform((now - _start_time) * 2.5)
    imgui.end()

    imgui.render()
    imgui.backends.opengl3_render_draw_data(imgui.get_draw_data())

    _frame_count += 1
    return _frame_count


def get_frame_count() -> int:
    return _frame_count


def get_click_count() -> int:
    return _click_count


def get_button_rect() -> Optional[Tuple[float, float, float, float]]:
    return _button_rect


def run_headless_smoke_tests() -> dict:
    """Verify wheel import, OpenGL3 binding, and headless draw-list generation."""
    version = str(imgui_bundle.__version__)
    if not version:
        raise AssertionError("imgui_bundle.__version__ is empty")

    op_doc = imgui.backends.opengl3_init.__doc__ or ""
    opengl3_bound = "glsl_version" in op_doc
    if not opengl3_bound:
        raise AssertionError(f"opengl3_init appears unbound (doc={op_doc!r})")

    submodules = list(getattr(imgui_bundle, "__bundle_submodules_available__", ()))
    if not submodules:
        raise AssertionError("No imgui_bundle submodules reported available")

    prev_ctx = None
    try:
        prev_ctx = imgui.get_current_context()
    except Exception:
        prev_ctx = None

    smoke_ctx = imgui.create_context()
    try:
        imgui.set_current_context(smoke_ctx)
        io = imgui.get_io()
        io.set_ini_filename(None)
        io.backend_flags |= int(imgui.BackendFlags_.renderer_has_textures)
        io.display_size = (800.0, 600.0)
        io.display_framebuffer_scale = (1.0, 1.0)
        io.delta_time = 1.0 / 60.0

        imgui.new_frame()
        imgui.set_next_window_pos((0.0, 0.0), imgui.Cond_.always)
        imgui.set_next_window_size((400.0, 300.0), imgui.Cond_.always)
        imgui.begin("Headless Smoke")
        imgui.text(f"imgui_bundle {version}")
        imgui.button("Tap")
        imgui.end()
        imgui.render()

        # Render a second frame so any first-frame auto-layout/appearing state settles.
        imgui.new_frame()
        imgui.set_next_window_pos((0.0, 0.0), imgui.Cond_.always)
        imgui.set_next_window_size((400.0, 300.0), imgui.Cond_.always)
        imgui.begin("Headless Smoke")
        imgui.text(f"imgui_bundle {version}")
        imgui.button("Tap")
        imgui.end()
        imgui.render()

        draw_data = imgui.get_draw_data()
        if not draw_data.valid:
            raise AssertionError("Headless draw_data.valid is False")
        if len(draw_data.cmd_lists) <= 0:
            raise AssertionError("Headless draw_data.cmd_lists is empty")
        if draw_data.total_vtx_count <= 0:
            raise AssertionError(f"Expected total_vtx_count > 0, got {draw_data.total_vtx_count}")
        if draw_data.total_idx_count <= 0:
            raise AssertionError(f"Expected total_idx_count > 0, got {draw_data.total_idx_count}")

        return {
            "version": version,
            "python_version": f"{sys.version_info.major}.{sys.version_info.minor}.{sys.version_info.micro}",
            "submodules_count": len(submodules),
            "opengl3_bound": opengl3_bound,
            "total_vtx_count": int(draw_data.total_vtx_count),
            "total_idx_count": int(draw_data.total_idx_count),
        }
    finally:
        if prev_ctx is not None:
            imgui.set_current_context(prev_ctx)
        imgui.destroy_context(smoke_ctx)
