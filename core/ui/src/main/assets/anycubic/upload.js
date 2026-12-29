// Runs before the scripts of Anycubic's own page https://cloud-universe.anycubic.com.
// Puts the G-code into the page's upload field and tells the app what the page does with it.
// Signing in, signing the requests and sending the file are left to the page.
(function (config) {
  'use strict';
  if (window.__orcinusUpload || window.top !== window) return;
  window.__orcinusUpload = true;

  function send(message) {
    try { OrcinusUpload.postMessage(JSON.stringify(message)); } catch (e) { /* the app is gone */ }
  }

  // The page keeps the login in sessionStorage only, until it closes; the app puts it back,
  // so the user signs in once.
  var signingIn = /[?&]code=/.test(location.search);
  if (config.session && !signingIn && !sessionStorage.getItem('vuex')) {
    sessionStorage.setItem('vuex', config.session);
  }

  function user() {
    try { return (JSON.parse(sessionStorage.getItem('vuex')) || {}).user || {}; } catch (e) { return {}; }
  }
  function token() { return user().uploadCenter_token || null; }

  var lastToken = null;
  function rememberSession() {
    var t = token();
    if (t && t !== lastToken) {
      lastToken = t;
      send({ t: 'session', v: JSON.stringify({ user: user() }) });
    }
  }

  function answer(xhr) {
    try {
      return typeof xhr.response === 'object' && xhr.response ? xhr.response : JSON.parse(xhr.responseText);
    } catch (e) { return null; }
  }

  // Uploads the user starts on the page by hand are reported too.
  var uploading = !!config.file;
  // Several requests may answer that the login expired; it is reported once for a page.
  var expired = false;
  function report(step, xhr) {
    var a = answer(xhr);
    if (a && a.code === 1) send({ t: step, ok: true });
    else if (!a || a.code !== 10001) send({ t: step, ok: false, msg: (a && a.msg) || ('HTTP ' + xhr.status) });
  }

  var open = XMLHttpRequest.prototype.open;
  var sendRequest = XMLHttpRequest.prototype.send;
  XMLHttpRequest.prototype.open = function (method, url) {
    this.__orcinus = { method: String(method).toUpperCase(), url: String(url) };
    return open.apply(this, arguments);
  };
  XMLHttpRequest.prototype.send = function (body) {
    var request = this.__orcinus, xhr = this;
    if (request && uploading && request.method === 'PUT') {
      send({ t: 'progress', loaded: 0, total: (body && body.size) || 0 });
      xhr.upload.addEventListener('progress', function (e) { send({ t: 'progress', loaded: e.loaded, total: e.total }); });
      xhr.addEventListener('loadend', function () {
        if (xhr.status < 200 || xhr.status > 299) send({ t: 'put', ok: false, msg: 'HTTP ' + xhr.status });
      });
    } else if (request && request.url.indexOf('/workbench/api') >= 0) {
      xhr.addEventListener('loadend', function () {
        var a = answer(xhr);
        if (a && a.code === 10001) {
          if (!expired) { expired = true; send({ t: 'expired' }); }
        } else if (!expired) rememberSession();
        if (uploading && request.url.indexOf('/lockStorageSpace') >= 0) report('lock', xhr);
        if (uploading && request.url.indexOf('/newUploadFile') >= 0) report('claim', xhr);
      });
    }
    return sendRequest.apply(this, arguments);
  };

  function uploadField() {
    return document.querySelector('.upload-resource input[type=file]') || document.querySelector('input.el-upload__input[type=file]');
  }

  function start(field) {
    send({ t: 'started' });
    fetch(config.file.url, { cache: 'no-store' }).then(function (r) {
      if (!r.ok) throw new Error('The file cannot be read');
      return r.blob();
    }).then(function (blob) {
      if (blob.size !== config.file.size) throw new Error('The file was not read completely');
      var transfer = new DataTransfer();
      transfer.items.add(new File([blob], config.file.name, { type: 'application/octet-stream' }));
      field.files = transfer.files;
      field.dispatchEvent(new Event('change', { bubbles: true }));
    }).catch(function (e) { send({ t: 'lock', ok: false, msg: String(e.message || e) }); });
  }

  var ready = false;
  var timer = setInterval(function () {
    if (expired || location.pathname !== '/file' || !token()) return;
    rememberSession();
    var field = uploadField();
    if (!field) return;
    clearInterval(timer);
    if (!ready) { ready = true; send({ t: 'ready' }); }
    if (config.file) start(field);
  }, 300);
})(__CONFIG__);
