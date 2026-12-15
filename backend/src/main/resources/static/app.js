'use strict';

/**
 * Access token хранится только в памяти вкладки. Refresh token браузер получает
 * в HttpOnly/SameSite cookie.
 */
const state = {
    accessToken: null,
    user: null,
    authors: [],
    posts: { page: 0, size: 25, totalPages: 0, query: '', content: [] },
    selectedPostIds: new Set(),
    activePostForNotes: null,
    notes: [],
    editingNote: null,
    usersPage: 0,
    auditPage: 0,
    refreshPromise: null
};

const $ = (id) => document.getElementById(id);
const escapeHtml = (value) => String(value ?? '').replace(/[&<>'"]/g, ch => ({'&':'&amp;','<':'&lt;','>':'&gt;',"'":'&#39;','"':'&quot;'}[ch]));
const roles = () => new Set((state.user?.roles || []).map(String));
const isAdmin = () => roles().has('ADMIN');
const canEdit = () => roles().has('EDITOR') || isAdmin();


/**
 * Коды ролей в API остаются английскими; в интерфейсе используются русские названия.
 */
function roleLabel(value) {
    return ({
        ADMIN: 'Администратор',
        EDITOR: 'Редактор',
        VIEWER: 'Наблюдатель'
    })[value] || value;
}

/** Русские имена полей для ошибок Bean Validation. */
function fieldLabel(value) {
    return ({
        externalId: 'внешний ID',
        title: 'заголовок',
        slug: 'адрес публикации',
        content: 'текст публикации',
        email: 'email',
        authorId: 'автор',
        status: 'статус',
        editorialScore: 'оценка качества',
        featured: 'избранное',
        tags: 'теги',
        version: 'версия'
    })[value] || value;
}

/** Приводит первую букву текста после двоеточия к нижнему регистру. */
function lowerFirst(value) {
    const text = String(value ?? '');
    return text ? text.charAt(0).toLocaleLowerCase('ru-RU') + text.slice(1) : text;
}

/**
 * Нормализует сообщения вида «поле: Ошибка» в «поле: ошибка».
 * Правило применяется и к сообщениям сервера.
 */
function normalizeAfterColon(value) {
    return String(value ?? '').replace(/:\s*([А-ЯЁA-Z])/g,
        (_, letter) => `: ${letter.toLocaleLowerCase('ru-RU')}`);
}

/**
 * Приводит ввод телефона к формату +7-999-999-99-99.
 * Если пользователь вставляет 8XXXXXXXXXX или 7XXXXXXXXXX, код страны
 * автоматически нормализуется к +7.
 */
function formatRussianPhone(value) {
    let digits = String(value ?? '').replace(/\D/g, '');

    if (digits.startsWith('8')) {
        digits = `7${digits.slice(1)}`;
    }

    if (digits.startsWith('7')) {
        digits = digits.slice(1);
    }

    digits = digits.slice(0, 10);

    let result = '+7-';
    if (!digits.length) return result;

    result += digits.slice(0, 3);
    if (digits.length > 3) result += `-${digits.slice(3, 6)}`;
    if (digits.length > 6) result += `-${digits.slice(6, 8)}`;
    if (digits.length > 8) result += `-${digits.slice(8, 10)}`;

    return result;
}

/**
 * Маска телефона:
 * - при фокусе сразу подставляет +7-;
 * - разрешает вводить только цифры и служебные клавиши;
 * - дефисы добавляет автоматически;
 * - вставленный текст очищает от букв и лишних знаков.
 */
function bindPhoneMask(input) {
    if (!input) return;

    input.addEventListener('focus', () => {
        if (!input.value) input.value = '+7-';
    });

    input.addEventListener('keydown', event => {
        const allowedKeys = new Set([
            'Backspace', 'Delete', 'ArrowLeft', 'ArrowRight',
            'Home', 'End', 'Tab', 'Enter'
        ]);

        if (event.ctrlKey || event.metaKey || allowedKeys.has(event.key) || /^\d$/.test(event.key)) {
            return;
        }

        event.preventDefault();
    });

    input.addEventListener('input', () => {
        input.value = formatRussianPhone(input.value);
    });

    input.addEventListener('blur', () => {
        if (input.value === '+7-') input.value = '';
    });
}

function toast(message, error = false) {
    const node = $('toast');
    node.textContent = message;
    node.className = `toast show${error ? ' error' : ''}`;
    clearTimeout(toast.timer);
    toast.timer = setTimeout(() => node.className = 'toast', 3500);
}


/**
 * Ошибки modal dialog выводятся внутри формы, а не через общий toast.
 */
function showFormError(form, message) {
    const box = form.querySelector('[data-form-error]');
    if (!box) {
        toast(message, true);
        return;
    }
    box.textContent = message;
    box.hidden = false;
}

/** Очищает локальное сообщение об ошибке перед новой отправкой формы. */
function clearFormError(form) {
    const box = form.querySelector('[data-form-error]');
    if (!box) return;
    box.textContent = '';
    box.hidden = true;
}

async function parseError(response) {
    try {
        const body = await response.json();
        const fields = body.validationErrors
            ? Object.entries(body.validationErrors)
                .map(([key, value]) => `${fieldLabel(key)}: ${lowerFirst(value)}`)
                .join('; ')
            : '';

        const message = `${body.message || response.statusText}${fields ? ` — ${fields}` : ''}${body.correlationId ? ` [${body.correlationId}]` : ''}`;
        return normalizeAfterColon(message);
    } catch (_) {
        return `${response.status} ${response.statusText}`;
    }
}

/**
 * Общая функция HTTP-вызова обрабатывает 401 и ограничивает повторный refresh.
 * Параллельные запросы используют один refreshPromise.
 */
async function api(path, options = {}, retry = true) {
    const headers = new Headers(options.headers || {});
    if (state.accessToken) headers.set('Authorization', `Bearer ${state.accessToken}`);
    if (options.body && !(options.body instanceof FormData) && !headers.has('Content-Type')) headers.set('Content-Type', 'application/json');
    const response = await fetch(`/api${path}`, {...options, headers, credentials: 'include'});
    if (response.status === 401 && retry) {
        const refreshed = await refreshAccessToken();
        if (refreshed) return api(path, options, false);
    }
    if (!response.ok) throw new Error(await parseError(response));
    if (response.status === 204) return null;
    const type = response.headers.get('content-type') || '';
    return type.includes('application/json') ? response.json() : response;
}

async function refreshAccessToken() {
    if (!state.refreshPromise) {
        state.refreshPromise = fetch('/api/auth/refresh', {
            method: 'POST', credentials: 'include', headers: {'Content-Type':'application/json'}, body: '{}'
        }).then(async response => {
            if (!response.ok) return false;
            const result = await response.json();
            state.accessToken = result.accessToken;
            state.user = result.user;
            return true;
        }).finally(() => state.refreshPromise = null);
    }
    return state.refreshPromise;
}

async function boot() {
    bindEvents();
    if (await refreshAccessToken()) {
        await enterApplication();
    } else {
        showLogin();
    }
}

function showLogin() {
    $('app-view').hidden = true;
    $('login-view').hidden = false;
    state.accessToken = null;
    state.user = null;
}

async function enterApplication() {
    $('login-view').hidden = true;
    $('app-view').hidden = false;
    applyRoleVisibility();
    $('current-user').innerHTML = `<strong>${escapeHtml(state.user.displayName)}</strong><br>${escapeHtml(state.user.email)}<br>${escapeHtml(state.user.roles.map(roleLabel).join(', '))}`;

    if (state.user.passwordChangeRequired) {
        toast('Для продолжения необходимо сменить временный пароль', true);
        const changed = await openPasswordDialog(true);
        if (!changed) return;
    }

    /*
     * Ошибка загрузки аналитики или справочников не считается ошибкой входа.
     * Пользователь остаётся в приложении и получает отдельное уведомление.
     */
    try {
        await Promise.all([loadAuthors(), loadDashboard()]);
    } catch (error) {
        console.error('[Блог-платформа] Initial data loading failed', error);
        toast(`Вход выполнен, но часть данных не загрузилась: ${error.message}`, true);
    }
}

function applyRoleVisibility() {
    document.querySelectorAll('.admin-only').forEach(node => node.hidden = !isAdmin());
    document.querySelectorAll('.teacher-only').forEach(node => node.hidden = !canEdit());
}

function switchTab(name) {
    document.querySelectorAll('.tab').forEach(tab => tab.classList.toggle('active', tab.id === `tab-${name}`));
    document.querySelectorAll('.nav-item').forEach(button => button.classList.toggle('active', button.dataset.tab === name));
    const titles = {
        dashboard: ['Аналитика','Сводная картина по публикациям'],
        posts: ['Публикации','Умный поиск, карточки и массовые операции'],
        authors: ['Авторы','Справочник авторов публикаций'],
        users: ['Пользователи','Роли, блокировка и временные пароли'],
        audit: ['Журнал аудита','История действий пользователей']
    };
    [$('page-title').textContent, $('page-subtitle').textContent] = titles[name];
    if (name === 'posts') loadPosts();
    if (name === 'authors') renderAuthors();
    if (name === 'users' && isAdmin()) loadUsers();
    if (name === 'audit' && isAdmin()) loadAudit();
    if (name === 'dashboard') loadDashboard();
}

async function loadDashboard() {
    try {
        const data = await api('/analytics/summary');
        const metrics = [
            ['Всего', data.total], ['Активные', data.active], ['В архиве', data.archived],
            ['Избранные', data.featuredCount], ['Оценка качества', data.editorialScore ?? '—']
        ];
        $('metric-grid').innerHTML = metrics.map(([name,value]) => `<article class="metric card"><span class="muted">${name}</span><strong>${value}</strong></article>`).join('');
        renderBars('chart-authors', data.byAuthor);
        renderBars('chart-status', data.byStatus);
        renderBars('chart-risk', data.byRisk);
    } catch (error) { toast(error.message, true); }
}

function renderBars(id, values) {
    const max = Math.max(1, ...values.map(item => item.count));

    const displayName = value => {
        if (id === 'chart-status') return statusLabel(value);
        if (id === 'chart-risk') return priorityLabel(value);
        return value;
    };

    $(id).innerHTML = values.length
        ? values.map(item => `<div class="bar-row"><span>${escapeHtml(displayName(item.name))}</span><progress value="${item.count}" max="${max}"></progress><strong>${item.count}</strong></div>`).join('')
        : '<p class="muted">Нет данных</p>';
}

async function loadAuthors() {
    try { state.authors = await api('/authors?activeOnly=false'); renderAuthors(); }
    catch (error) { toast(error.message, true); }
}

function renderAuthors() {
    const body = $('authors-body');
    if (!body) return;
    body.innerHTML = state.authors.map(group => `<tr>
        <td><strong>${escapeHtml(group.code)}</strong></td><td>${escapeHtml(group.name || '—')}</td><td>${group.activeSinceYear ?? '—'}</td>
        <td><span class="badge ${group.active ? 'success' : ''}">${group.active ? 'Да' : 'Нет'}</span></td>
        <td class="admin-only"><div class="actions"><button class="secondary" data-group-edit="${group.id}">Изменить</button><button class="secondary" data-group-toggle="${group.id}">${group.active ? 'Отключить' : 'Включить'}</button></div></td>
    </tr>`).join('');
    applyRoleVisibility();
}

async function loadPosts(page = state.posts.page) {
    try {
        const q = encodeURIComponent(state.posts.query);
        const sort = encodeURIComponent($('post-sort').value);
        const result = await api(`/posts?q=${q}&page=${page}&size=${state.posts.size}&sort=${sort}`);
        state.posts = {...state.posts, ...result};
        state.selectedPostIds.clear();
        renderPosts();
    } catch (error) { toast(error.message, true); }
}

function renderPosts() {
    $('posts-body').innerHTML = state.posts.content.map(post => `<tr class="${post.archived ? 'archived' : ''}">
        <td class="teacher-only"><input type="checkbox" data-post-select="${post.id}"></td>
        <td><strong>${escapeHtml(post.title)}</strong><br><small class="muted">${escapeHtml(post.externalId || '')}</small></td>
        <td>${escapeHtml(state.authors.find(a => a.id === post.authorId)?.name || post.authorCode || '—')}</td><td>${escapeHtml(statusLabel(post.status))}</td>
        <td>${post.editorialScore ?? '—'}</td><td>${post.featured ? '<span class="badge warning">Да</span>' : 'Нет'}</td>
        <td><span class="badge risk-${post.priority}">${escapeHtml(priorityLabel(post.priority))}</span></td>
        <td>${post.tags.map(tag => `<span class="badge">${escapeHtml(tag)}</span>`).join(' ') || '—'}</td>
        <td><div class="actions">
            <button class="secondary" data-post-view="${post.id}">Карточка</button>
            <button class="secondary" data-post-notes="${post.id}">Комментарии</button>
            ${canEdit() ? `<button class="secondary" data-post-edit="${post.id}">Изменить</button><button class="danger-outline" data-post-archive="${post.id}">${post.archived ? 'Восстановить' : 'В архив'}</button>` : ''}
            ${isAdmin() && post.archived ? `<button class="danger-outline" data-post-purge="${post.id}">Удалить навсегда</button>` : ''}
        </div></td>
    </tr>`).join('') || '<tr><td colspan="9" class="muted">Публикации не найдены</td></tr>';
    $('posts-page').textContent = `Страница ${state.posts.page + 1} из ${Math.max(1,state.posts.totalPages)} · записей ${state.posts.totalElements}`;
    $('posts-prev').disabled = state.posts.first;
    $('posts-next').disabled = state.posts.last;
    $('select-all-posts').checked = false;
    applyRoleVisibility();
}

function postForm(post = null, readOnly = false) {
    const groupOptions = ['<option value="">Выберите автора</option>', ...state.authors.filter(g => g.active || g.id === post?.authorId).map(g => `<option value="${g.id}" ${g.id === post?.authorId ? 'selected' : ''}>${escapeHtml(g.name || g.code)}</option>`)].join('');
    return `<div class="dialog-head"><h3>${post ? (readOnly ? 'Публикация' : 'Изменение публикации') : 'Новая публикация'}</h3><button type="button" data-close-dialog="entity-dialog" class="icon-button">×</button></div>
    <div class="form-grid">
      <label>Адрес (slug)<input name="slug" required maxlength="200" value="${escapeHtml(post?.slug || '')}" ${readOnly?'disabled':''}></label>
      <label>Заголовок<input name="title" required maxlength="200" value="${escapeHtml(post?.title || '')}" ${readOnly?'disabled':''}></label>
      <label class="wide">Текст<textarea name="content" required maxlength="20000" ${readOnly?'disabled':''}>${escapeHtml(post?.content || '')}</textarea></label>
      <label>External ID<input name="externalId" required maxlength="200" value="${escapeHtml(post?.externalId || '')}" ${readOnly?'disabled':''}></label>
      <label>Автор<select required name="authorId" ${readOnly?'disabled':''}>${groupOptions}</select></label>
      <label>Статус<select name="status" ${readOnly?'disabled':''}>${statusOptions(post?.status, readOnly || !post)}</select></label>
      <label>Оценка качества (0–100)<input name="editorialScore" type="number" min="0" max="100" step="0.01" inputmode="decimal" placeholder="Например, 68.50" value="${post?.editorialScore ?? ''}" ${readOnly?'disabled':''}></label>
      <label class="inline"><input name="featured" type="checkbox" ${post?.featured?'checked':''} ${readOnly?'disabled':''}> В избранном</label>
      <label class="span-2">Теги через запятую<input name="tags" maxlength="1000" value="${escapeHtml((post?.tags || []).join(', '))}" ${readOnly?'disabled':''}></label>
    </div>
    ${readOnly ? '' : '<div class="form-message error" data-form-error hidden></div><button class="primary" type="submit">Сохранить</button>'}`;
}

async function openPost(id = null, readOnly = false) {
    const post = id ? await api(`/posts/${id}`) : null;
    const form = $('entity-form');
    form.innerHTML = postForm(post, readOnly);


    form.onsubmit = readOnly ? null : async event => {
        event.preventDefault();
        clearFormError(form);

        /*
         * reportValidity() запускает нативную browser-валидацию до похода в backend.
         * Так пользователь сразу видит проблему в конкретном поле.
         */
        if (!form.reportValidity()) return;

        const data = new FormData(form);
        const payload = {
            externalId: empty(data.get('externalId')), title: data.get('title'), slug: data.get('slug'), content: empty(data.get('content')),
            authorId: empty(data.get('authorId')), status: data.get('status'), editorialScore: empty(data.get('editorialScore')) ? Number(data.get('editorialScore')) : null,
            featured: data.get('featured') === 'on', tags: String(data.get('tags') || '').split(',').map(v => v.trim()).filter(Boolean), version: post?.version ?? null
        };
        try {
            await api(id ? `/posts/${id}` : '/posts', {method: id ? 'PUT' : 'POST', body: JSON.stringify(payload)});
            $('entity-dialog').close(); toast('Карточка сохранена'); await Promise.all([loadPosts(), loadDashboard()]);
        } catch (error) {
            showFormError(form, error.message);
        }
    };
    $('entity-dialog').showModal();
}

async function archivePost(id) {
    const post = state.posts.content.find(item => item.id === id);
    const action = post?.archived ? 'восстановить' : 'переместить в архив';
    if (!confirm(`Действительно ${action} карточку?`)) return;
    try {
        await api(post.archived ? `/posts/${id}/restore` : `/posts/${id}`, {method: post.archived ? 'POST' : 'DELETE'});
        toast('Операция выполнена'); await Promise.all([loadPosts(), loadDashboard()]);
    } catch (error) { toast(error.message, true); }
}

async function openNotes(postId) {
    state.activePostForNotes = postId;
    $('note-form').hidden = !canEdit();
    resetNoteForm();
    await renderNotes();
    $('notes-dialog').showModal();
}

async function renderNotes() {
    try {
        const list = await api(`/posts/${state.activePostForNotes}/notes`);
        state.notes = list;
        $('notes-list').innerHTML = list.map(note => {
            const canChange = canEdit() && (isAdmin() || state.user?.id === note.authorId);
            return `<article class="note"><div class="note-meta"><span>${escapeHtml(note.authorName)} · ${formatDate(note.createdAt)}</span><span>${note.pinned ? 'Закреплён' : ''}</span></div>
                <p>${escapeHtml(note.body).replace(/\n/g, '<br>')}</p>
                ${canChange ? `<div class="actions"><button class="secondary" data-note-edit="${note.id}">Изменить</button>
                    <button class="danger-outline" data-note-delete="${note.id}">Удалить</button></div>` : ''}</article>`;
        }).join('') || '<p class="muted">Комментариев пока нет</p>';
    } catch (error) { toast(error.message, true); }
}

function resetNoteForm() {
    state.editingNote = null;
    $('note-form').reset();
    $('note-submit').textContent = 'Добавить комментарий';
    $('note-cancel').hidden = true;
}

async function saveNote(event) {
    event.preventDefault();
    const note = state.editingNote;
    const path = `/posts/${state.activePostForNotes}/notes${note ? '/' + note.id : ''}`;
    try {
        await api(path, {method: note ? 'PUT' : 'POST', body: JSON.stringify({
            body: $('note-body').value, pinned: $('note-pinned').checked, version: note?.version ?? null
        })});
        resetNoteForm();
        await renderNotes();
    } catch (error) { toast(error.message, true); }
}

async function noteAction(event) {
    const edit = event.target.closest('[data-note-edit]');
    const remove = event.target.closest('[data-note-delete]');
    if (edit) {
        const note = state.notes.find(item => item.id === edit.dataset.noteEdit);
        if (!note) return;
        state.editingNote = note;
        $('note-body').value = note.body;
        $('note-pinned').checked = note.pinned;
        $('note-submit').textContent = 'Сохранить комментарий';
        $('note-cancel').hidden = false;
        $('note-body').focus();
    } else if (remove && confirm('Удалить комментарий?')) {
        try {
            await api(`/posts/${state.activePostForNotes}/notes/${remove.dataset.noteDelete}`, {method: 'DELETE'});
            resetNoteForm();
            await renderNotes();
        } catch (error) { toast(error.message, true); }
    }
}
async function bulkAction() {
    if (!state.selectedPostIds.size) return toast('Выберите хотя бы одну публикацию', true);
    const action = prompt('Действие: ARCHIVE, RESTORE, SET_STATUS, ADD_TAG, REMOVE_TAG', 'ARCHIVE');
    if (!action) return;
    const payload = {ids: [...state.selectedPostIds], action: action.toUpperCase(), status: null, tag: null};
    if (payload.action === 'SET_STATUS') payload.status = prompt('Статус: REVIEW, PUBLISHED, ARCHIVED', 'REVIEW');
    if (payload.action === 'ADD_TAG' || payload.action === 'REMOVE_TAG') payload.tag = prompt('Тег');
    try {
        const result = await api('/posts/bulk', {method:'POST', body:JSON.stringify(payload)});
        toast(`Успешно: ${result.succeeded}; ошибок: ${result.failures.length}`); await Promise.all([loadPosts(), loadDashboard()]);
    } catch (error) { toast(error.message, true); }
}

async function exportCsv() {
    try {
        const response = await api(`/posts/export?q=${encodeURIComponent(state.posts.query)}`);
        const blob = await response.blob();
        const url = URL.createObjectURL(blob);
        const link = document.createElement('a'); link.href = url; link.download = `posts-${new Date().toISOString().slice(0,10)}.csv`; link.click();
        URL.revokeObjectURL(url);
    } catch (error) { toast(error.message, true); }
}

function groupForm(group = null) {
    return `<div class="dialog-head"><h3>${group?'Изменение':'Новая'} автор</h3><button type="button" data-close-dialog="entity-dialog" class="icon-button">×</button></div>
    <label>Код<input name="code" required maxlength="50" value="${escapeHtml(group?.code || '')}"></label>
    <label>Название<input name="name" maxlength="200" value="${escapeHtml(group?.name || '')}"></label>
    <label>Год начала работы<input name="activeSinceYear" type="number" min="2000" max="2100" value="${group?.activeSinceYear ?? ''}"></label>
    <label class="inline"><input name="active" type="checkbox" ${group?.active !== false?'checked':''}> Активна</label>
    <button class="primary">Сохранить</button>`;
}

async function openAuthor(id = null) {
    const group = id ? state.authors.find(g => g.id === id) : null;
    const form = $('entity-form'); form.innerHTML = groupForm(group);
    form.onsubmit = async event => {
        event.preventDefault(); const data = new FormData(form);
        const payload = {code:data.get('code'), name:empty(data.get('name')), activeSinceYear:empty(data.get('activeSinceYear'))?Number(data.get('activeSinceYear')):null, active:data.get('active')==='on', version:group?.version??null};
        try { await api(id?`/authors/${id}`:'/authors',{method:id?'PUT':'POST',body:JSON.stringify(payload)}); $('entity-dialog').close(); toast('Автор сохранена'); await loadAuthors(); }
        catch (error) { toast(error.message,true); }
    }; $('entity-dialog').showModal();
}

async function toggleAuthor(id) {
    const group = state.authors.find(g => g.id === id);
    try { await api(`/authors/${id}/active?active=${!group.active}&version=${group.version}`,{method:'PATCH'}); await loadAuthors(); }
    catch (error) { toast(error.message,true); }
}

async function loadUsers(pageNumber = state.usersPage) {
    try {
        const page = await api(`/admin/users?page=${pageNumber}&size=15&sort=email,asc`);
        state.usersPage = page.page;
        showPage('users', page);
        $('users-body').innerHTML = page.content.map(user => `<tr><td>${escapeHtml(user.email)}</td><td>${escapeHtml(user.displayName)}</td><td>${user.roles.map(r=>`<span class="badge">${escapeHtml(roleLabel(r))}</span>`).join(' ')}</td><td>${user.enabled?'Да':'Нет'}</td><td>${user.passwordChangeRequired?'Да':'Нет'}</td><td><div class="actions"><button class="secondary" data-user-edit="${user.id}">Изменить</button><button class="secondary" data-user-reset="${user.id}">Сбросить пароль</button></div></td></tr>`).join('');
        state.users = page.content;
    } catch (error) { toast(error.message,true); }
}

function userForm(user = null) {
    const checked = role => user?.roles.includes(role) || (!user && role==='VIEWER');
    return `<div class="dialog-head"><h3>${user?'Изменение':'Новый'} пользователь</h3><button type="button" data-close-dialog="entity-dialog" class="icon-button">×</button></div>
    <label>Email<input name="email" type="email" required maxlength="254" value="${escapeHtml(user?.email||'')}"></label>
    <label>Отображаемое имя<input name="displayName" required maxlength="160" value="${escapeHtml(user?.displayName||'')}"></label>
    ${user?'': '<label>Временный пароль<input name="temporaryPassword" type="password" required minlength="12" maxlength="128"></label>'}
    <fieldset><legend>Роли</legend>${['VIEWER','EDITOR','ADMIN'].map(r=>`<label class="inline"><input type="checkbox" name="roles" value="${r}" ${checked(r)?'checked':''}> ${escapeHtml(roleLabel(r))}</label>`).join('')}</fieldset>
    ${user?`<label class="inline"><input type="checkbox" name="enabled" ${user.enabled?'checked':''}> Активен</label>`:''}
    <button class="primary">Сохранить</button>`;
}

async function openUser(id = null) {
    const user = id ? state.users.find(u=>u.id===id) : null;
    const form=$('entity-form'); form.innerHTML=userForm(user);
    form.onsubmit=async event=>{event.preventDefault(); const data=new FormData(form); const payload={email:data.get('email'),displayName:data.get('displayName'),roles:data.getAll('roles'),...(user?{enabled:data.get('enabled')==='on',version:user.version}:{temporaryPassword:data.get('temporaryPassword')})};
        try{await api(id?`/admin/users/${id}`:'/admin/users',{method:id?'PUT':'POST',body:JSON.stringify(payload)});$('entity-dialog').close();toast('Пользователь сохранён');await loadUsers();}catch(error){toast(error.message,true);}};
    $('entity-dialog').showModal();
}

async function resetUserPassword(id) {
    const password=prompt('Новый временный пароль (не менее 12 символов, регистры, цифра и спецсимвол)'); if(!password)return;
    try{await api(`/admin/users/${id}/reset-password`,{method:'POST',body:JSON.stringify({temporaryPassword:password})});toast('Пароль сброшен');await loadUsers();}catch(error){toast(error.message,true);}
}

async function loadAudit(pageNumber = state.auditPage) {
    try {
        const q=encodeURIComponent($('audit-search').value.trim());
        const sort=encodeURIComponent($('audit-sort').value);
        const page=await api(`/admin/audit?q=${q}&page=${pageNumber}&size=20&sort=${sort}`);
        state.auditPage = page.page;
        showPage('audit', page);
        $('audit-body').innerHTML=page.content.map(item=>`<tr><td>${formatDate(item.occurredAt)}</td><td>${escapeHtml(item.actorEmail||'system')}</td><td>${escapeHtml(item.eventType)}</td><td>${escapeHtml(item.entityType||'—')}</td><td>${escapeHtml(item.summary)}</td><td><code>${escapeHtml(item.correlationId||'—')}</code></td></tr>`).join('');
    } catch(error){toast(error.message,true);}
}

function showPage(prefix, page) {
    $(prefix + '-page').textContent = `Страница ${page.page + 1} из ${Math.max(1, page.totalPages)}`;
    $(prefix + '-prev').disabled = page.first;
    $(prefix + '-next').disabled = page.last;
}

function openPasswordDialog(required=false) {
    return new Promise(resolve => {
        const dialog = $('entity-dialog');
        const form = $('entity-form');

        const currentPasswordField = required
            ? ''
            : '<label>Текущий пароль<input name="current" type="password" required maxlength="128" autocomplete="current-password"></label>';

        form.innerHTML = `<div class="dialog-head"><h3>${required ? 'Установка постоянного пароля' : 'Смена пароля'}</h3>${required ? '' : '<button type="button" data-close-dialog="entity-dialog" class="icon-button">×</button>'}</div>
            ${currentPasswordField}
            <label>Новый пароль<input name="next" type="password" required minlength="12" maxlength="128" autocomplete="new-password"></label>
            <label>Повторите новый пароль<input name="confirm" type="password" required minlength="12" maxlength="128" autocomplete="new-password"></label>
            <p class="muted">Минимум 12 символов: верхний/нижний регистр, цифра и специальный символ.</p>
            <button class="primary">${required ? 'Установить пароль' : 'Изменить'}</button>`;

        let completed = false;

        const onClose = () => {
            dialog.removeEventListener('close', onClose);
            if (!completed) resolve(false);
        };
        dialog.addEventListener('close', onClose);

        form.onsubmit = async event => {
            event.preventDefault();

            const data = new FormData(form);
            const next = String(data.get('next') || '');
            const confirm = String(data.get('confirm') || '');

            if (next !== confirm) {
                toast('Новые пароли не совпадают', true);
                return;
            }

            try {
                if (required) {
                    await api('/auth/change-initial-password', {
                        method: 'POST',
                        body: JSON.stringify({newPassword: next})
                    });

                    /*
                     * Access JWT был выпущен до смены пароля и ещё содержит
                     * passwordChangeRequired=true. Refresh-cookie ротируется, после чего
                     * клиент получает новый access JWT с актуальным значением из БД.
                     */
                    const refreshed = await refreshAccessToken();
                    if (!refreshed) {
                        completed = true;
                        dialog.close();
                        showLogin();
                        toast('Пароль изменён, но сессию не удалось обновить. Войдите новым паролем.', true);
                        resolve(false);
                        return;
                    }

                    state.user.passwordChangeRequired = false;
                    completed = true;
                    dialog.close();
                    toast('Постоянный пароль установлен');
                    resolve(true);
                    return;
                }

                await api('/auth/change-password', {
                    method: 'POST',
                    body: JSON.stringify({
                        currentPassword: data.get('current'),
                        newPassword: next
                    })
                });

                completed = true;
                dialog.close();
                toast('Пароль изменён. Выполните вход заново.');
                resolve(true);
                await logout();
            } catch (error) {
                toast(error.message, true);
            }
        };

        dialog.showModal();
    });
}

async function logout() {
    try { await fetch('/api/auth/logout',{method:'POST',credentials:'include',headers:{'Content-Type':'application/json'},body:'{}'}); } catch (_) {}
    showLogin();
}

function bindEvents() {
    $('login-form').addEventListener('submit', async event => {
        event.preventDefault();

        const form = $('login-form');
        const button = form.querySelector('button[type="submit"]');
        const errorNode = $('login-error');

        errorNode.hidden = true;
        button.disabled = true;
        const originalCaption = button.textContent;
        button.textContent = 'Входим…';

        try {
            const response = await fetch('/api/auth/login', {
                method: 'POST',
                credentials: 'include',
                headers: {'Content-Type':'application/json'},
                body: JSON.stringify({
                    email: $('login-email').value,
                    password: $('login-password').value,
                    clientType: 'WEB'
                })
            });

            if (!response.ok) {
                throw new Error(await parseError(response));
            }

            const result = await response.json();
            state.accessToken = result.accessToken;
            state.user = result.user;
            $('login-password').value = '';

            await enterApplication();
        } catch (error) {
            /*
             * Если ошибка возникает после успешного HTTP login, экран входа снова
             * открывается и сообщение выводится в видимой форме.
             */
            console.error('[Блог-платформа] Login flow failed', error);
            showLogin();
            errorNode.textContent = error.message || 'Не удалось выполнить вход';
            errorNode.hidden = false;
        } finally {
            button.disabled = false;
            button.textContent = originalCaption;
        }
    });
    $('navigation').addEventListener('click',event=>{const button=event.target.closest('[data-tab]');if(button&&!button.hidden)switchTab(button.dataset.tab);});
    $('logout').addEventListener('click',logout); $('change-password').addEventListener('click',()=>openPasswordDialog(false));
    $('search-posts').addEventListener('click',()=>{state.posts.query=$('post-search').value.trim();state.posts.page=0;loadPosts(0);});
    $('post-search').addEventListener('keydown',event=>{if(event.key==='Enter')$('search-posts').click();});
    $('posts-prev').addEventListener('click',()=>loadPosts(state.posts.page-1)); $('posts-next').addEventListener('click',()=>loadPosts(state.posts.page+1));
    $('post-sort').addEventListener('change', () => loadPosts(0));
    $('add-post').addEventListener('click',()=>openPost()); $('bulk-action').addEventListener('click',bulkAction); $('export-csv').addEventListener('click',exportCsv);
    $('import-csv').addEventListener('click',()=>{$('csv-result').textContent='';$('csv-apply').disabled=true;$('csv-dialog').showModal();});
    $('add-group').addEventListener('click',()=>openAuthor()); $('add-user').addEventListener('click',()=>openUser());
    $('search-audit').addEventListener('click', () => loadAudit(0));
    $('audit-sort').addEventListener('change', () => loadAudit(0));
    $('users-prev').addEventListener('click', () => loadUsers(state.usersPage - 1));
    $('users-next').addEventListener('click', () => loadUsers(state.usersPage + 1));
    $('audit-prev').addEventListener('click', () => loadAudit(state.auditPage - 1));
    $('audit-next').addEventListener('click', () => loadAudit(state.auditPage + 1));
    $('posts-body').addEventListener('click',event=>handlePostTableClick(event));
    $('posts-body').addEventListener('change',event=>{const checkbox=event.target.closest('[data-post-select]');if(checkbox){checkbox.checked?state.selectedPostIds.add(checkbox.dataset.postSelect):state.selectedPostIds.delete(checkbox.dataset.postSelect);}});
    $('select-all-posts').addEventListener('change',event=>{document.querySelectorAll('[data-post-select]').forEach(cb=>{cb.checked=event.target.checked;event.target.checked?state.selectedPostIds.add(cb.dataset.postSelect):state.selectedPostIds.delete(cb.dataset.postSelect);});});
    $('authors-body').addEventListener('click',event=>{const edit=event.target.closest('[data-group-edit]');const toggle=event.target.closest('[data-group-toggle]');if(edit)openAuthor(edit.dataset.groupEdit);if(toggle)toggleAuthor(toggle.dataset.groupToggle);});
    $('users-body').addEventListener('click',event=>{const edit=event.target.closest('[data-user-edit]');const reset=event.target.closest('[data-user-reset]');if(edit)openUser(edit.dataset.userEdit);if(reset)resetUserPassword(reset.dataset.userReset);});
    $('note-form').addEventListener('submit', saveNote);
    $('note-cancel').addEventListener('click', resetNoteForm);
    $('notes-list').addEventListener('click', noteAction);
    $('csv-preview').addEventListener('click',()=>runCsv(false)); $('csv-apply').addEventListener('click',()=>runCsv(true));
    document.body.addEventListener('click',event=>{const close=event.target.closest('[data-close-dialog]');if(close)$(close.dataset.closeDialog).close();});
}

function handlePostTableClick(event) {
    const view=event.target.closest('[data-post-view]'), edit=event.target.closest('[data-post-edit]'), notes=event.target.closest('[data-post-notes]'), archive=event.target.closest('[data-post-archive]');
    if(view)openPost(view.dataset.postView,true); if(edit)openPost(edit.dataset.postEdit,false); if(notes)openNotes(notes.dataset.postNotes); if(archive)archivePost(archive.dataset.postArchive);
    const purge = event.target.closest('[data-post-purge]');
    if (purge && confirm('Удалить архивную публикацию и её комментарии без возможности восстановления?')) {
        api(`/posts/${purge.dataset.postPurge}/permanent`, {
            method: 'DELETE', headers: {'X-Confirm-Delete': 'PERMANENTLY_DELETE'}
        }).then(() => Promise.all([loadPosts(), loadDashboard()])).catch(error => toast(error.message, true));
    }
}

async function runCsv(apply) {
    const file=$('csv-file').files[0]; if(!file)return toast('Выберите CSV-файл',true);
    const form=new FormData();form.append('file',file);
    try{const result=await api(`/posts/import/${apply?'apply':'preview'}?mode=${$('csv-mode').value}`,{method:'POST',body:form});$('csv-result').textContent=JSON.stringify(result,null,2);$('csv-apply').disabled=apply?true:result.invalidRows>0;if(apply){toast('Импорт завершён');await Promise.all([loadPosts(),loadDashboard()]);}}catch(error){toast(error.message,true);$('csv-result').textContent=error.message;}
}

function statusOptions(selected = 'DRAFT', readOnly = false) {
    const next = {DRAFT: 'REVIEW', REVIEW: 'PUBLISHED', PUBLISHED: 'ARCHIVED'}[selected];
    const options = !readOnly && next ? [selected, next] : [selected];
    return options.map(v => `<option value="${v}" ${v === selected ? 'selected' : ''}>${statusLabel(v)}</option>`).join('');
}
function statusLabel(value){return ({DRAFT:'Черновик',REVIEW:'На проверке',ARCHIVED:'Архивный статус',PUBLISHED:'Опубликована'})[value]||value;}
function priorityLabel(value){return ({NOT_APPLICABLE:'Не применяется',LOW:'Низкий',MEDIUM:'Средний',HIGH:'Высокий',CRITICAL:'Критический'})[value]||value;}
function formatDate(value){return value?new Intl.DateTimeFormat('ru-RU',{dateStyle:'short',timeStyle:'short'}).format(new Date(value)):'—';}
function empty(value){const normalized=String(value??'').trim();return normalized||null;}

boot().catch(error => {
    console.error('[Блог-платформа] Boot failed', error);
    showLogin();
    toast(error.message || 'Не удалось инициализировать приложение', true);
});
