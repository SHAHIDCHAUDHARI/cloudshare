let csrf;
let filesPage = 0;
let historyPage = 0;
let historyFile;
let editingFile;
let filesRequest = 0;
let historyRequest = 0;

async function adminRequest(path, options = {}) {
  const response = await fetch(path, { ...options, cache: 'no-store' });
  if (response.redirected || response.status === 401) {
    location.assign('/admin/login');
    throw new Error('Your session has ended.');
  }
  if (!response.ok) {
    const body = await response.json().catch(() => ({}));
    throw new Error(body.error || 'The request could not be completed. Try again.');
  }
  return response.status === 204 ? null : response.json();
}

function showStatus(message, error = false) {
  $('adminStatus').textContent = message;
  $('adminStatus').classList.toggle('admin-error', error);
  $('adminStatus').hidden = !message;
}

function element(tag, text, className) {
  const node = document.createElement(tag);
  if (text !== undefined) node.textContent = text;
  if (className) node.className = className;
  return node;
}

function button(text, onClick, className = '') {
  const node = element('button', text, ('admin-button ' + className).trim());
  node.type = 'button';
  node.addEventListener('click', onClick);
  return node;
}

function updatePagination(prefix, result) {
  $(prefix + 'Pages').hidden = result.pages < 2;
  $(prefix + 'Page').textContent = `Page ${result.page + 1} of ${result.pages}`;
  $(prefix + 'Prev').disabled = result.page === 0;
  $(prefix + 'Next').disabled = result.page + 1 >= result.pages;
}

function updateCountdowns() {
  document.querySelectorAll('[data-expires]').forEach(cell => {
    const remaining = Date.parse(cell.dataset.expires) - Date.now();
    cell.textContent = remaining <= 0 ? 'Expired' : timeLeft(remaining);
    cell.classList.toggle('expired', remaining <= 0);
    cell.closest('tr').querySelector('[data-edit-file]').disabled = remaining <= 0;
  });
}

function fileRow(file) {
  const row = element('tr');
  const name = element('td');
  const link = element('a', file.name, 'share-link');
  link.href = '/f/' + encodeURIComponent(file.token);
  link.target = '_blank';
  link.rel = 'noopener noreferrer';
  name.append(link, element('small', file.contentType || 'Unknown file type', 'file-type'));

  const remaining = element('td', undefined, 'file-time');
  remaining.dataset.expires = file.expiresAt;
  remaining.title = fmtDate(new Date(file.expiresAt));

  const actions = element('td');
  const controls = element('div', undefined, 'actions');
  const remove = button('Delete', () => deleteFile(file, remove), 'danger');
  const edit = button('Edit', () => openEditor(file));
  edit.dataset.editFile = '';
  controls.append(edit, button('History', () => openHistory(file)), remove);
  actions.append(controls);

  row.append(name, element('td', formatSize(file.size)),
    element('td', fmtDate(new Date(file.uploadedAt))), remaining,
    element('td', file.downloads.toLocaleString()), actions);
  return row;
}

async function loadFiles(page = filesPage) {
  const request = ++filesRequest;
  $('refreshFiles').disabled = true;
  try {
    const result = await adminRequest('/admin/files?page=' + page);
    if (request !== filesRequest) return;
    if (page > 0 && page >= result.pages) {
      await loadFiles(Math.max(0, result.pages - 1));
      return;
    }
    filesPage = result.page;
    $('fileCount').textContent = result.total.toLocaleString() + (result.total === 1 ? ' file' : ' files');
    $('filesEmpty').hidden = result.total !== 0;
    $('filesBody').replaceChildren(...result.items.map(fileRow));
    updateCountdowns();
    updatePagination('file', result);
  } catch (error) {
    if (request === filesRequest) showStatus(error.message, true);
  } finally {
    if (request === filesRequest) $('refreshFiles').disabled = !csrf;
  }
}

async function deleteFile(file, control) {
  if (!window.confirm(`Delete “${file.name}”? Its share link will stop working and its download history will be removed.`)) return;
  control.disabled = true;
  showStatus('');
  try {
    await adminRequest('/admin/files/' + encodeURIComponent(file.token), {
      method: 'DELETE',
      headers: { [csrf.headerName]: csrf.token }
    });
    showStatus('Deleted ' + file.name);
    await loadFiles();
  } catch (error) {
    showStatus(error.message, true);
  } finally {
    control.disabled = false;
  }
}

function openEditor(file) {
  editingFile = file;
  $('editForm').reset();
  $('editName').textContent = file.name;
  showEditStatus('');
  $('editDialog').showModal();
}

function showEditStatus(message, error = false) {
  const status = $('editStatus');
  status.textContent = message;
  status.classList.toggle('admin-error', error);
  status.hidden = !message;
}

async function replaceFile(event) {
  event.preventDefault();
  const submit = $('submitEdit');
  if (submit.disabled) return;
  const input = $('editFile');
  const replacement = input.files[0];
  if (!replacement?.size) {
    showEditStatus('Choose a non-empty file.', true);
    return;
  }
  if (replacement.size > 50 * 1024 * 1024) {
    showEditStatus('Maximum file size is 50 MB.', true);
    return;
  }
  const body = new FormData(event.currentTarget);
  const path = '/admin/files/' + encodeURIComponent(editingFile.token) + '/replace';
  submit.disabled = input.disabled = $('cancelEdit').disabled = true;
  showEditStatus('Uploading replacement…');
  try {
    await adminRequest(path, {
      method: 'POST',
      headers: { [csrf.headerName]: csrf.token },
      body
    });
    $('editDialog').close();
    showStatus('Replaced with ' + replacement.name + '. The share link is unchanged.');
    await loadFiles();
  } catch (error) {
    showEditStatus(error.message, true);
  } finally {
    submit.disabled = input.disabled = $('cancelEdit').disabled = false;
  }
}

function openHistory(file) {
  historyFile = file;
  $('historyName').textContent = file.name;
  $('historyBody').replaceChildren();
  $('historyPages').hidden = true;
  $('historyDialog').showModal();
  loadHistory(0);
}

async function loadHistory(page) {
  const request = ++historyRequest;
  $('historyStatus').textContent = 'Loading download history…';
  $('historyPrev').disabled = true;
  $('historyNext').disabled = true;
  try {
    const result = await adminRequest('/admin/files/' + encodeURIComponent(historyFile.token) + '/downloads?page=' + page);
    if (request !== historyRequest) return;
    historyPage = result.page;
    $('historyStatus').textContent = result.total
      ? result.total.toLocaleString() + (result.total === 1 ? ' recorded download' : ' recorded downloads')
      : 'No downloads recorded for this file.';
    const rows = result.items.map(entry => {
      const row = element('tr');
      row.append(element('td', entry.visitorId, 'visitor-id'),
        element('td', fmtDate(new Date(entry.downloadedAt))));
      return row;
    });
    $('historyBody').replaceChildren(...rows);
    updatePagination('history', result);
  } catch (error) {
    if (request === historyRequest) $('historyStatus').textContent = error.message;
  }
}

async function init() {
  const login = $('loginForm');
  if (login && new URLSearchParams(location.search).has('error')) {
    showStatus('Username or password is incorrect.', true);
  }
  try {
    csrf = await adminRequest('/admin/csrf');
    $('csrfField').name = csrf.parameterName;
    $('csrfField').value = csrf.token;
  } catch (error) {
    showStatus(error.message, true);
    return;
  }

  if (login) {
    $('signIn').disabled = false;
    return;
  }

  $('signOut').disabled = false;
  $('refreshFiles').addEventListener('click', () => {
    showStatus('');
    loadFiles();
  });
  $('filePrev').addEventListener('click', () => loadFiles(filesPage - 1));
  $('fileNext').addEventListener('click', () => loadFiles(filesPage + 1));
  $('historyPrev').addEventListener('click', () => loadHistory(historyPage - 1));
  $('historyNext').addEventListener('click', () => loadHistory(historyPage + 1));
  $('historyDialog').addEventListener('close', () => { historyRequest++; });
  $('editForm').addEventListener('submit', replaceFile);
  $('cancelEdit').addEventListener('click', () => $('editDialog').close());
  $('editDialog').addEventListener('cancel', event => {
    if ($('submitEdit').disabled) event.preventDefault();
  });
  setInterval(updateCountdowns, 1000);
  loadFiles();
}

init();
