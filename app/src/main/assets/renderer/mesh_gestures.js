// Feed the engine's desktop camera controls exactly once per gesture. Its raw
// touch handler interprets even tiny contact jitter as a large camera orbit.
function installMeshGestures(canvas, ready, requestRender) {
  const slop = 10; // CSS pixels, independent of screen density
  const zoomStep = Math.log(1.11); // the engine zooms one notch per wheel event
  let start, cursor, span, button;

  function mouse(type, point, key = 0) {
    canvas.dispatchEvent(new MouseEvent(type, {
      view: window, bubbles: true, cancelable: true,
      clientX: point.x, clientY: point.y, button: key,
      buttons: type === 'mousedown' || (type === 'mousemove' && button != null)
        ? (key === 1 ? 4 : 1) : 0
    }));
    requestRender();
  }

  function press(key) {
    cursor = start;
    mouse('mousemove', cursor);
    button = key;
    mouse('mousedown', cursor, key);
  }

  function reset() {
    if (button != null) mouse('mouseup', cursor, button);
    button = start = cursor = span = null;
  }

  function handle(event) {
    if (event.target !== canvas) return;
    event.preventDefault();
    event.stopImmediatePropagation();
    const touches = event.touches;
    if (!ready() || event.type === 'touchcancel' || touches.length > 2) {
      reset();
      return;
    }
    if (event.type === 'touchend') {
      // Ignore the remaining finger after a pinch until the next fresh contact.
      const tap = start && span == null && button == null && !touches.length;
      const point = start;
      if (tap) press(0);
      reset();
      if (tap) mouse('click', point);
      return;
    }

    const [a, b] = touches;
    const point = b ? { x: (a.clientX + b.clientX) / 2, y: (a.clientY + b.clientY) / 2 }
                    : { x: a.clientX, y: a.clientY };
    const distance = b ? Math.max(12, Math.hypot(a.clientX - b.clientX, a.clientY - b.clientY)) : null;
    if (event.type === 'touchstart') {
      reset();
      start = point;
      span = distance;
      return;
    }
    if (!start) return;
    if (b) {
      const steps = Math.trunc(Math.log(distance / span) / zoomStep);
      // Accumulate small movements, including reversals, without depending on
      // how often the WebView delivers events. Bound work for abrupt jumps.
      for (let i = 0; i < Math.min(6, Math.abs(steps)); i++) {
        canvas.dispatchEvent(new WheelEvent('wheel', {
          clientX: point.x, clientY: point.y, deltaY: -Math.sign(steps) * 100,
          bubbles: true, cancelable: true
        }));
      }
      span *= Math.exp(steps * zoomStep);
    }
    const dx = point.x - start.x, dy = point.y - start.y;
    const length = Math.hypot(dx, dy);
    if (button == null && length <= slop) return;
    if (button == null) press(b ? 1 : 0); // middle button pans, left orbits or edits a handle
    const scale = Math.max(0, 1 - slop / Math.max(1, length));
    const next = {
      x: Math.round(start.x + dx * scale * (b ? 0.75 : 0.24)),
      y: Math.round(start.y + dy * scale * (b ? 0.75 : 0.18))
    };
    if (next.x !== cursor.x || next.y !== cursor.y) {
      cursor = next;
      mouse('mousemove', cursor, button);
    }
  }

  for (const type of ['touchstart', 'touchmove', 'touchend', 'touchcancel']) {
    window.addEventListener(type, handle, { capture: true, passive: false });
  }
  window.addEventListener('blur', reset);
  window.addEventListener('resize', reset);
}
