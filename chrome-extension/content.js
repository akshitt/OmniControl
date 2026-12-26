(() => {
  const MIN_SCALE = 1.0;
  const MAX_SCALE = 1.75;
  const STEP = 0.05;

  let currentMode = "fit"; // "fit" | "scale" | "fill"
  let currentScale = 1.0;
  let activeVideo = null;
  let toastTimer = null;

  function clampScale(s) {
    return Math.min(MAX_SCALE, Math.max(MIN_SCALE, Math.round(s * 100) / 100));
  }

  function collectVideos(root, out) {
    if (!root) return;
    const vids = root.querySelectorAll ? root.querySelectorAll("video") : [];
    for (const v of vids) out.push(v);
    const all = root.querySelectorAll ? root.querySelectorAll("*") : [];
    for (const el of all) {
      if (el.shadowRoot) collectVideos(el.shadowRoot, out);
    }
  }

  function findPrimaryVideo() {
    const candidates = [];
    collectVideos(document, candidates);
    let best = null;
    let bestArea = 0;
    for (const v of candidates) {
      if (!v.videoWidth || !v.videoHeight) continue;
      const r = v.getBoundingClientRect();
      if (r.width < 120 || r.height < 80) continue;
      const area = r.width * r.height + (v.paused ? 0 : 1e9);
      if (area > bestArea) {
        bestArea = area;
        best = v;
      }
    }
    return best;
  }

  function computeFillScale(video) {
    const vw = video.videoWidth;
    const vh = video.videoHeight;
    const rect = video.getBoundingClientRect();
    if (!vw || !vh || !rect.width || !rect.height) return 1.0;

    const videoAR = vw / vh;
    const boxAR = rect.width / rect.height;

    let picW, picH;
    if (videoAR > boxAR) {
      picW = rect.width;
      picH = rect.width / videoAR;
    } else {
      picH = rect.height;
      picW = rect.height * videoAR;
    }

    const targetW = window.innerWidth || rect.width;
    const targetH = window.innerHeight || rect.height;
    let fillScale = Math.max(targetW / picW, targetH / picH);

    // Fallback for videos with baked-in letterbox bars inside a 16:9 stream
    if (fillScale < 1.03) {
      fillScale = 1.18;
    }
    return Math.min(fillScale, 2.5);
  }

  function showToast(label) {
    if (window.top !== window && !document.fullscreenElement) return;
    let el = document.getElementById("watchpad-zoom-toast");
    if (!el) {
      el = document.createElement("div");
      el.id = "watchpad-zoom-toast";
      Object.assign(el.style, {
        position: "fixed",
        top: "20px",
        left: "50%",
        transform: "translateX(-50%)",
        zIndex: "2147483647",
        padding: "6px 14px",
        borderRadius: "999px",
        background: "rgba(15, 23, 42, 0.85)",
        color: "#38BDF8",
        border: "1px solid rgba(56, 189, 248, 0.45)",
        fontFamily: "system-ui, -apple-system, sans-serif",
        fontSize: "13px",
        fontWeight: "600",
        pointerEvents: "none",
        transition: "opacity 160ms ease"
      });
      (document.fullscreenElement || document.body || document.documentElement).appendChild(el);
    } else if (document.fullscreenElement && el.parentElement !== document.fullscreenElement) {
      document.fullscreenElement.appendChild(el);
    }
    el.textContent = label;
    el.style.opacity = "1";
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => {
      if (el) el.style.opacity = "0";
    }, 950);
  }

  function applyScaleToVideo(video, scale) {
    if (Math.abs(scale - 1.0) < 0.002) {
      video.style.removeProperty("transform");
      video.style.removeProperty("transform-origin");
      video.style.removeProperty("transition");
    } else {
      video.style.setProperty("transition", "transform 160ms ease-out", "important");
      video.style.setProperty("transform-origin", "center center", "important");
      video.style.setProperty("transform", `scale(${scale.toFixed(4)})`, "important");
      if (video.parentElement) {
        video.parentElement.style.setProperty("overflow", "hidden", "important");
      }
    }
  }

  function applyZoom(mode, showHud = true) {
    if (mode === "fit") {
      currentMode = "fit";
      currentScale = 1.0;
    } else if (mode === "up") {
      currentMode = "scale";
      currentScale = clampScale(currentScale + STEP);
    } else if (mode === "down") {
      currentScale = clampScale(currentScale - STEP);
      currentMode = currentScale <= 1.001 ? "fit" : "scale";
    } else if (mode === "fill") {
      currentMode = "fill";
      currentScale = 1.0;
    } else if (mode === "scale") {
      currentScale = clampScale(currentScale);
    }

    const video = findPrimaryVideo();
    if (!video) return;

    activeVideo = video;
    const effectiveScale =
      currentMode === "fit"
        ? 1.0
        : currentMode === "fill"
        ? computeFillScale(video)
        : currentScale;

    applyScaleToVideo(video, effectiveScale);

    if (showHud) {
      const label =
        currentMode === "fit"
          ? "Zoom: 1.00× (Fit)"
          : currentMode === "fill"
          ? `Zoom: Crop to Fit (${effectiveScale.toFixed(2)}×)`
          : `Zoom: ${effectiveScale.toFixed(2)}×`;
      showToast(label);
    }
  }

  chrome.runtime.onMessage.addListener((msg) => {
    if (msg && msg.type === "WATCHPAD_ZOOM" && msg.mode) {
      applyZoom(msg.mode, true);
    }
  });

  const reapplyIfNeeded = () => {
    if (currentMode !== "fit" && activeVideo) {
      setTimeout(() => applyZoom(currentMode, false), 120);
    }
  };
  document.addEventListener("fullscreenchange", reapplyIfNeeded);
  window.addEventListener("resize", reapplyIfNeeded);
})();
