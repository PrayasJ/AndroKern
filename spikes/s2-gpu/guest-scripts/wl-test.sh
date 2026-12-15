apt-get install -y --no-install-recommends weston libwayland-client0 libwayland-egl1 libwayland-server0 2>&1 | tail -2
mkdir -p /tmp/xdg; chmod 700 /tmp/xdg
export XDG_RUNTIME_DIR=/tmp/xdg
weston --backend=headless --renderer=pixman --socket=wl-test --idle-time=0 > /tmp/weston.log 2>&1 &
WP=$!
sleep 5
export WAYLAND_DISPLAY=wl-test
export __EGL_VENDOR_LIBRARY_FILENAMES=/opt/androkern-gpu/share/glvnd/egl_vendor.d/50_androkern.json
export MESA_LOADER_DRIVER_OVERRIDE=zink LIBGL_KOPPER_DRI2=1 MESA_VK_WSI_DEBUG=sw
echo "== eglinfo wayland"
eglinfo -B -p wayland 2>&1 | head -30
echo "== es2gears_wayland"
timeout 12 es2gears_wayland -info 2>&1 | tail -10
kill $WP
echo "== weston log"
tail -6 /tmp/weston.log
