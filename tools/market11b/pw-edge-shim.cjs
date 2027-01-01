// Local bench preload shim (outside repo): fallback Playwright channel 'chrome' -> 'msedge'
// when Google Chrome is absent on the workstation, matching Lot 11A execution conditions.
const fs = require('node:fs');
const Module = require('node:module');

const hasChrome =
  fs.existsSync('C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe') ||
  fs.existsSync('C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe') ||
  fs.existsSync((process.env.LOCALAPPDATA || '') + '\\Google\\Chrome\\Application\\chrome.exe');

if (!hasChrome) {
  const origLoad = Module._load;
  Module._load = function patchedLoad(request, parent, isMain) {
    const mod = origLoad.apply(this, arguments);
    if (
      mod &&
      mod.chromium &&
      typeof mod.chromium.launch === 'function' &&
      !mod.chromium.__edgeFallbackWrapped
    ) {
      const origLaunch = mod.chromium.launch.bind(mod.chromium);
      mod.chromium.launch = function patchedLaunch(options, ...rest) {
        if (options && options.channel === 'chrome') {
          return origLaunch({ ...options, channel: 'msedge' }, ...rest);
        }
        return origLaunch(options, ...rest);
      };
      mod.chromium.__edgeFallbackWrapped = true;
    }
    return mod;
  };
}
