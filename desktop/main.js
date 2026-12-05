const { app, BrowserWindow, session, desktopCapturer } = require('electron');
const { serverUrl } = require('./config.json');
app.whenReady().then(() => {
  session.defaultSession.setPermissionRequestHandler((wc, perm, cb) => cb(true));
  session.defaultSession.setDisplayMediaRequestHandler(async (req, cb) => {
    const s = await desktopCapturer.getSources({ types: ['screen'] });
    cb({ video: s[0] });
  });
  const w = new BrowserWindow({ width: 1100, height: 780, backgroundColor: '#0d0a1d', autoHideMenuBar: true });
  w.loadURL(serverUrl);
});
app.on('window-all-closed', () => app.quit());
