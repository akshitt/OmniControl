const COMMAND_TO_MODE = {
  "zoom-down": "down",
  "zoom-fit": "fit",
  "zoom-up": "up",
  "zoom-fill": "fill"
};

chrome.commands.onCommand.addListener(async (command) => {
  const mode = COMMAND_TO_MODE[command];
  if (!mode) return;

  try {
    const [tab] = await chrome.tabs.query({ active: true, currentWindow: true });
    if (tab && typeof tab.id === "number") {
      chrome.tabs.sendMessage(tab.id, { type: "WATCHPAD_ZOOM", mode }, () => {
        // Ignore frames without listeners
        void chrome.runtime.lastError;
      });
    }
  } catch {
    // Ignore transient tab query errors
  }
});
