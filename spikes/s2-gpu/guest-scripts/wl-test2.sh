mkdir -p /tmp/xdg; chmod 700 /tmp/xdg
export XDG_RUNTIME_DIR=/tmp/xdg
weston --backend=headless --renderer=pixman --socket=wl-test --idle-time=0 > /tmp/weston.log 2>&1 &
WP=$!
sleep 5
export WAYLAND_DISPLAY=wl-test
export __EGL_VENDOR_LIBRARY_FILENAMES=/opt/androkern-gpu/share/glvnd/egl_vendor.d/50_androkern.json
export MESA_LOADER_DRIVER_OVERRIDE=zink LIBGL_KOPPER_DRI2=1 MESA_VK_WSI_DEBUG=sw
echo "== es2gears_wayland (line buffered, 16 s)"
timeout 16 stdbuf -oL -eL es2gears_wayland 2>&1 | grep -v "plugin\|decorations" | tail -8
echo "== es2gears_wayland with vsync off? (-fullscreen not used)"
kill $WP
