// ==================== GLOBALS ====================
const TOKEN = localStorage.getItem('poxai_token');
const USER = JSON.parse(localStorage.getItem('poxai_user') || '{}');
let allServices = [];
let currentRentPrice = 0;

if (!TOKEN) window.location.href = 'login.html';

// ==================== INIT ====================
document.addEventListener('DOMContentLoaded', () => {
    showWelcome();
    initDashboard();
});

// ==================== WELCOME ANIMATION ====================
function showWelcome() {
    const overlay = document.getElementById('welcomeOverlay');
    const textEl = document.getElementById('welcomeText');
    const lines = [
        `> Conectando a PoxAI...`,
        `> Usuario: ${USER.username || 'unknown'}`,
        `> Rol: ${USER.role || 'user'}`,
        `> Inicializando módulos SMM...`,
        `> Farm Controller: LISTO`,
        `> Marketplace BoxPhone: ACTIVO`,
        `> Bienvenido al sistema.`
    ];

    let lineIdx = 0;
    let charIdx = 0;
    let html = '';

    function typeNext() {
        if (lineIdx >= lines.length) {
            setTimeout(() => {
                overlay.style.transition = 'opacity 0.5s';
                overlay.style.opacity = '0';
                setTimeout(() => overlay.style.display = 'none', 500);
            }, 500);
            return;
        }

        const line = lines[lineIdx];
        if (charIdx < line.length) {
            html += line[charIdx];
            textEl.innerHTML = html + '<span class="welcome-cursor"></span>';
            charIdx++;
            setTimeout(typeNext, 25 + Math.random() * 20);
        } else {
            html += '<br>';
            lineIdx++;
            charIdx = 0;
            setTimeout(typeNext, 200);
        }
    }
    typeNext();
}

// ==================== API HELPER ====================
async function api(url, method = 'GET', body = null) {
    const opts = {
        method,
        headers: {
            'Content-Type': 'application/json',
            'Authorization': `Bearer ${TOKEN}`
        }
    };
    if (body) opts.body = JSON.stringify(body);
    const res = await fetch(url, opts);
    if (res.status === 401) {
        localStorage.removeItem('poxai_token');
        localStorage.removeItem('poxai_user');
        window.location.href = 'login.html?expired=1';
        return;
    }
    const data = await res.json();
    if (!res.ok) throw new Error(data.detail || 'Error');
    return data;
}

// ==================== TOAST ====================
function toast(msg, type = 'info') {
    const container = document.getElementById('toastContainer');
    const el = document.createElement('div');
    el.className = `toast toast-${type}`;
    el.textContent = msg;
    container.appendChild(el);
    setTimeout(() => el.remove(), 4000);
}

// ==================== NAVIGATION ====================
function showSection(name) {
    document.querySelectorAll('.section').forEach(s => s.classList.remove('active'));
    document.querySelectorAll('.nav-item').forEach(n => n.classList.remove('active'));

    const section = document.getElementById(`section-${name}`);
    if (section) section.classList.add('active');

    const navItem = document.querySelector(`.nav-item[data-section="${name}"]`);
    if (navItem) navItem.classList.add('active');

    // Load data for section
    switch(name) {
        case 'dashboard': loadDashboard(); break;
        case 'smm': loadServices(); break;
        case 'orders': loadOrders(); break;
        case 'farm': loadAutomations(); loadDevices(); break;
        case 'marketplace': loadMarketplace(); break;
        case 'transactions': loadTransactions(); break;
        case 'admin-users': loadAdminUsers(); break;
        case 'admin-orders': loadAdminOrders(); break;
        case 'admin-services': loadAdminServices(); break;
        case 'admin-automations': loadAdminAutomations(); break;
    }

    // Close mobile sidebar
    document.getElementById('sidebar').classList.remove('open');
}

function toggleSidebar() {
    document.getElementById('sidebar').classList.toggle('open');
}

// ==================== MODAL ====================
function openModal(id) { document.getElementById(id).classList.add('active'); }
function closeModal(id) { document.getElementById(id).classList.remove('active'); }

// ==================== INIT DASHBOARD ====================
async function initDashboard() {
    document.getElementById('userInfo').textContent = `${USER.username} • ${USER.role}`;
    document.getElementById('balanceAmount').textContent = `$${(USER.balance || 0).toFixed(2)}`;

    if (USER.api_key) {
        document.getElementById('apiKeyDisplay').textContent = USER.api_key;
        document.getElementById('apiKeyFull').textContent = USER.api_key;
    }

    if (USER.role === 'admin') {
        document.getElementById('adminNav').style.display = 'block';
    }

    loadDashboard();
}

function copyApiKey() {
    navigator.clipboard.writeText(USER.api_key || '');
    toast('API Key copiada', 'success');
}

// ==================== LOAD DASHBOARD ====================
async function loadDashboard() {
    try {
        const orders = await api('/api/orders');
        const devices = await api('/api/devices');

        document.getElementById('statOrders').textContent = orders.length;
        document.getElementById('statDevices').textContent = devices.length;
        document.getElementById('statBalance').textContent = `$${(USER.balance || 0).toFixed(2)}`;

        // Recent orders
        const tbody = document.getElementById('recentOrdersTable');
        tbody.innerHTML = orders.slice(0, 5).map(o => `
            <tr>
                <td>#${o.id}</td>
                <td>${o.service_name}</td>
                <td>${o.quantity.toLocaleString()}</td>
                <td>$${o.total_price.toFixed(2)}</td>
                <td><span class="badge badge-${o.status}">${o.status}</span></td>
                <td>${new Date(o.created_at).toLocaleDateString()}</td>
            </tr>
        `).join('') || '<tr><td colspan="6" style="text-align:center; color:var(--text-muted)">Sin pedidos</td></tr>';

        if (USER.role === 'admin') {
            try {
                const stats = await api('/api/admin/stats');
                document.getElementById('statOrders').textContent = stats.total_orders;
                document.getElementById('statDevices').textContent = `${stats.online_devices}/${stats.total_devices}`;
                document.getElementById('statListings').textContent = stats.total_listings;
                document.getElementById('statBalance').textContent = `$${stats.total_revenue}`;
            } catch(e) {}
        }
    } catch(e) {
        console.error(e);
    }
}

// ==================== SMM SERVICES ====================
async function loadServices() {
    try {
        allServices = await api('/api/services');
        renderServices(allServices);
    } catch(e) { toast('Error cargando servicios', 'error'); }
}

function renderServices(services) {
    const grid = document.getElementById('servicesGrid');
    const platformIcons = {
        instagram: '📸', tiktok: '🎵', facebook: '👤',
        youtube: '▶️', twitter: '🐦', telegram: '✈️'
    };
    const platformColors = {
        instagram: '#E1306C', tiktok: '#ff0050', facebook: '#1877F2',
        youtube: '#FF0000', twitter: '#1DA1F2', telegram: '#0088cc'
    };

    grid.innerHTML = services.map(s => `
        <div class="service-card" onclick="openOrderModal(${s.id})">
            <div class="service-platform" style="color: ${platformColors[s.platform] || 'var(--neon-cyan)'}">
                ${platformIcons[s.platform] || '🌐'} ${s.platform.toUpperCase()}
            </div>
            <div class="service-name">${s.name}</div>
            <div class="service-price">$${s.price_per_1000.toFixed(2)} <span>/ 1000</span></div>
            <div class="service-info">
                <span>Min: ${s.min_quantity.toLocaleString()}</span>
                <span>Max: ${s.max_quantity.toLocaleString()}</span>
            </div>
        </div>
    `).join('') || '<div class="empty-state"><div class="icon">🛒</div><p>No hay servicios disponibles</p></div>';
}

function filterServices(platform) {
    document.querySelectorAll('.filter-tab').forEach(t => t.classList.remove('active'));
    event.target.classList.add('active');

    if (platform === 'all') {
        renderServices(allServices);
    } else {
        renderServices(allServices.filter(s => s.platform === platform));
    }
}

function openOrderModal(serviceId) {
    const service = allServices.find(s => s.id === serviceId);
    if (!service) return;

    document.getElementById('orderServiceId').value = serviceId;
    document.getElementById('orderServiceInfo').innerHTML = `
        <div style="margin-bottom:15px; padding:12px; background:var(--bg-input); border-radius:8px;">
            <div style="font-weight:600; margin-bottom:5px;">${service.name}</div>
            <div style="color:var(--neon-green); font-family:'Orbitron',monospace;">$${service.price_per_1000.toFixed(2)} / 1000</div>
            <div style="font-size:12px; color:var(--text-muted); margin-top:5px;">Min: ${service.min_quantity} | Max: ${service.max_quantity}</div>
        </div>
    `;

    const qtyInput = document.getElementById('orderQuantity');
    qtyInput.min = service.min_quantity;
    qtyInput.max = service.max_quantity;
    qtyInput.value = service.min_quantity;
    qtyInput.oninput = () => {
        const total = (parseInt(qtyInput.value) / 1000) * service.price_per_1000;
        document.getElementById('orderTotal').textContent = `$${total.toFixed(2)}`;
    };
    qtyInput.oninput();

    openModal('orderModal');
}

async function submitOrder(e) {
    e.preventDefault();
    try {
        const data = await api('/api/orders', 'POST', {
            service_id: parseInt(document.getElementById('orderServiceId').value),
            target_url: document.getElementById('orderUrl').value,
            quantity: parseInt(document.getElementById('orderQuantity').value)
        });
        toast(`Pedido #${data.id} creado — $${data.total_price.toFixed(2)}`, 'success');
        USER.balance = data.balance;
        localStorage.setItem('poxai_user', JSON.stringify(USER));
        document.getElementById('balanceAmount').textContent = `$${data.balance.toFixed(2)}`;
        closeModal('orderModal');
    } catch(e) {
        toast(e.message, 'error');
    }
}

// ==================== ORDERS ====================
async function loadOrders() {
    try {
        const orders = await api('/api/orders');
        const tbody = document.getElementById('ordersTable');
        tbody.innerHTML = orders.map(o => `
            <tr>
                <td>#${o.id}</td>
                <td>${o.service_name}</td>
                <td><span class="platform-icon ${o.platform}">${o.platform}</span></td>
                <td style="max-width:200px; overflow:hidden; text-overflow:ellipsis;">${o.target_url}</td>
                <td>${o.quantity.toLocaleString()}</td>
                <td>$${o.total_price.toFixed(2)}</td>
                <td>
                    <div style="background:var(--bg-input); border-radius:4px; overflow:hidden; height:6px; width:80px;">
                        <div style="background:var(--neon-cyan); height:100%; width:${o.progress}%;"></div>
                    </div>
                    <span style="font-size:11px; color:var(--text-muted);">${o.progress}%</span>
                </td>
                <td><span class="badge badge-${o.status}">${o.status}</span></td>
                <td>${new Date(o.created_at).toLocaleDateString()}</td>
            </tr>
        `).join('') || '<tr><td colspan="9" style="text-align:center; color:var(--text-muted)">Sin pedidos</td></tr>';
    } catch(e) { toast('Error cargando pedidos', 'error'); }
}

// ==================== AUTOMATIZACIONES (MI FARM) ====================
let automations = [];

async function loadAutomations() {
    const grid = document.getElementById('automationsGrid');
    if (!grid) return;
    try {
        const res = await fetch('/api/automations', { headers: { 'Authorization': `Bearer ${token}` } });
        if (!res.ok) throw new Error('Error cargando');
        automations = await res.json();
    } catch(e) {
        console.error('Error cargando automatizaciones:', e);
        automations = [];
    }
    if (automations.length === 0) {
        grid.innerHTML = `
            <div class="empty-state" style="padding: 30px; text-align: center; border: 1px dashed rgba(0,255,255,0.2); border-radius: 10px;">
                <div class="icon" style="font-size: 40px; margin-bottom: 10px;">⚡</div>
                <p style="color: var(--text-secondary);">No tienes automatizaciones creadas aún.</p>
                <p style="color: var(--text-muted); font-size: 12px;">Haz clic en "+ Crear Automatización" para empezar.</p>
            </div>`;
        return;
    }
    const actionNames = {social_like:'Like',social_follow:'Follow',social_comment:'Comentar',social_share:'Compartir',social_view:'Ver'};
    grid.innerHTML = automations.map(a => `
        <div class="automation-card" style="background: var(--card-bg); border: 1px solid rgba(0,255,255,0.1); border-radius: 10px; padding: 18px; margin-bottom: 12px;">
            <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 10px;">
                <span style="color: var(--neon-cyan); font-family: 'Orbitron', sans-serif; font-size: 14px;">${a.name}</span>
                <span class="badge badge-${a.status === 'running' ? 'online' : a.status === 'paused' ? 'warning' : a.status === 'completed' ? 'online' : 'offline'}" style="font-size: 10px; padding: 3px 8px;">
                    ${a.status === 'running' ? '▶ ACTIVA' : a.status === 'paused' ? '⏸ PAUSADA' : a.status === 'completed' ? '✅ COMPLETADA' : '⏹ DETENIDA'}
                </span>
            </div>
            <div style="display: grid; grid-template-columns: 1fr 1fr; gap: 5px; font-size: 12px; color: var(--text-secondary); margin-bottom: 12px;">
                <div>🎯 Plataforma: <span style="color: var(--text-primary)">${a.platform}</span></div>
                <div>⚡ Acción: <span style="color: var(--text-primary)">${actionNames[a.action_type] || a.action_type}</span></div>
                <div>🔢 Cantidad/ejecución: <span style="color: var(--neon-green)">${a.quantity}</span></div>
                <div>⏱️ Intervalo: <span style="color: var(--text-primary)">${a.interval_seconds}s</span></div>
                <div>📱 Dispositivos: <span style="color: var(--text-primary)">${a.device_ids === 'all' ? 'Todos' : a.device_ids}</span></div>
                <div>📊 Progreso: <span style="color: var(--neon-green)">${a.progress}${a.total_executions > 0 ? '/' + a.total_executions : '/∞'}</span></div>
                ${USER.role === 'admin' ? `<div>👤 Asignado: <span style="color: var(--neon-purple)">${a.assigned_username || 'Todos'}</span></div>` : ''}
            </div>
            ${a.target_url ? `<div style="font-size: 11px; color: var(--text-muted); margin-bottom: 10px;">🔗 ${a.target_url}</div>` : ''}
            <div style="display: flex; gap: 8px; flex-wrap: wrap;">
                ${a.status !== 'running' ? `<button class="btn btn-sm btn-green" onclick="startAutomation(${a.id})">▶ Iniciar</button>` : ''}
                ${a.status === 'running' ? `<button class="btn btn-sm btn-primary" onclick="pauseAutomation(${a.id})">⏸ Pausar</button>` : ''}
                ${a.status !== 'stopped' ? `<button class="btn btn-sm" style="background:#ff5722;" onclick="stopAutomation(${a.id})">⏹ Detener</button>` : ''}
                ${USER.role === 'admin' ? `<button class="btn btn-sm btn-red" onclick="deleteAutomation(${a.id})">🗑️ Eliminar</button>` : ''}
            </div>
        </div>
    `).join('');
}

async function submitAutomation(e) {
    e.preventDefault();
    const data = {
        name: document.getElementById('autoName').value,
        platform: document.getElementById('autoPlatform').value,
        action_type: document.getElementById('autoAction').value,
        target_url: document.getElementById('autoTarget').value || null,
        quantity: parseInt(document.getElementById('autoQuantity').value) || 1,
        interval_seconds: parseInt(document.getElementById('autoInterval')?.value) || 60,
        device_ids: document.getElementById('autoDevices').value || 'all',
        total_executions: parseInt(document.getElementById('autoTotalExec')?.value) || 0,
        comment_text: document.getElementById('autoComment')?.value || null,
        assigned_user_id: document.getElementById('autoAssignUser')?.value ? parseInt(document.getElementById('autoAssignUser').value) : null
    };
    try {
        const res = await fetch('/api/automations', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json', 'Authorization': `Bearer ${token}` },
            body: JSON.stringify(data)
        });
        if (!res.ok) throw new Error('Error creando');
        toast('Automatización creada', 'success');
        closeModal('createAutomationModal');
        e.target.reset();
        loadAutomations();
    } catch(e) {
        toast('Error al crear automatización', 'error');
    }
}

async function startAutomation(id) {
    await fetch(`/api/automations/${id}/start`, { method: 'POST', headers: { 'Authorization': `Bearer ${token}` } });
    toast('Automatización iniciada', 'success');
    loadAutomations();
}

async function pauseAutomation(id) {
    await fetch(`/api/automations/${id}/pause`, { method: 'POST', headers: { 'Authorization': `Bearer ${token}` } });
    toast('Automatización pausada', 'success');
    loadAutomations();
}

async function stopAutomation(id) {
    await fetch(`/api/automations/${id}/stop`, { method: 'POST', headers: { 'Authorization': `Bearer ${token}` } });
    toast('Automatización detenida', 'success');
    loadAutomations();
}

async function deleteAutomation(id) {
    if (!confirm('¿Eliminar esta automatización?')) return;
    await fetch(`/api/automations/${id}`, { method: 'DELETE', headers: { 'Authorization': `Bearer ${token}` } });
    toast('Automatización eliminada', 'success');
    loadAutomations();
    loadAdminAutomations();
}

// ==================== ADMIN: TABLA AUTOMATIZACIONES ====================
async function loadAdminAutomations() {
    const table = document.getElementById('adminAutomationsTable');
    if (!table) return;
    try {
        const res = await fetch('/api/automations', { headers: { 'Authorization': `Bearer ${token}` } });
        if (!res.ok) return;
        const autos = await res.json();
        const actionNames = {social_like:'Like',social_follow:'Follow',social_comment:'Comentar',social_share:'Compartir',social_view:'Ver'};
        const statusBadge = s => s === 'running' ? 'online' : s === 'paused' ? 'warning' : s === 'completed' ? 'online' : 'offline';
        const statusText = s => s === 'running' ? '▶ ACTIVA' : s === 'paused' ? '⏸ PAUSADA' : s === 'completed' ? '✅ COMPLETADA' : '⏹ DETENIDA';
        table.innerHTML = autos.map(a => `
            <tr>
                <td>${a.id}</td>
                <td>${a.name}</td>
                <td>${actionNames[a.action_type] || a.action_type}</td>
                <td>${a.platform}</td>
                <td><span style="color: var(--neon-purple)">${a.assigned_username || 'Todos'}</span></td>
                <td>${a.interval_seconds}s</td>
                <td>${a.progress}${a.total_executions > 0 ? '/' + a.total_executions : '/∞'}</td>
                <td><span class="badge badge-${statusBadge(a.status)}">${statusText(a.status)}</span></td>
                <td>
                    ${a.status !== 'running' ? `<button class="btn btn-sm btn-green" onclick="startAutomation(${a.id});loadAdminAutomations()">▶</button>` : `<button class="btn btn-sm btn-primary" onclick="pauseAutomation(${a.id});loadAdminAutomations()">⏸</button>`}
                    <button class="btn btn-sm btn-red" onclick="deleteAutomation(${a.id})">🗑️</button>
                </td>
            </tr>
        `).join('');
    } catch(e) { console.error(e); }
}

// ==================== DEVICES (MI FARM) ====================
let dashboardWs = null;

function initDashboardWs() {
    if (dashboardWs && dashboardWs.readyState === WebSocket.OPEN) return;
    const wsProtocol = location.protocol === 'https:' ? 'wss:' : 'ws:';
    dashboardWs = new WebSocket(`${wsProtocol}//${location.host}/ws/dashboard`);

    dashboardWs.onmessage = (event) => {
        const data = JSON.parse(event.data);
        if (data.type === 'device_online' || data.type === 'device_offline' || data.type === 'device_update') {
            loadDevices();
        } else if (data.type === 'task_result') {
            const status = data.status || 'unknown';
            const result = data.result || {};
            if (status === 'completed') {
                // Si es scan_buttons, mostrar modal con tabla de botones
                if (result.buttons && Array.isArray(result.buttons)) {
                    showScanResults(result);
                } else {
                    toast(`✅ Tarea completada: ${JSON.stringify(result).substring(0, 200)}`, 'success');
                }
            } else if (status === 'failed') {
                toast(`❌ Tarea falló: ${result.error || JSON.stringify(result).substring(0, 200)}`, 'error');
            } else {
                toast(`📋 Tarea ${status}: ${JSON.stringify(result).substring(0, 200)}`, 'info');
            }
        } else if (data.type === 'device_log') {
            console.log(`[${data.device_name}] ${data.message}`);
        }
    };

    dashboardWs.onclose = () => {
        setTimeout(initDashboardWs, 3000);
    };
}

// Iniciar WebSocket del dashboard al cargar
initDashboardWs();

async function loadDevices() {
    try {
        const devices = await api('/api/devices');
        const grid = document.getElementById('devicesGrid');
        grid.innerHTML = devices.map(d => `
            <div class="device-card ${d.online ? 'online' : 'offline'}">
                <div class="device-header">
                    <span class="device-name">📱 ${d.device_name}</span>
                    <span class="badge badge-${d.online ? 'online' : 'offline'}">${d.online ? 'ONLINE' : 'OFFLINE'}</span>
                </div>
                <div class="device-info">Modelo: ${d.device_model || 'N/A'}</div>
                <div class="device-info">IP: ${d.ip_address || 'N/A'}</div>
                <div class="device-info">Batería: ${d.battery}%</div>
                <div class="device-info">Tarea: ${d.current_task || 'Ninguna'}</div>
                ${d.online ? `
                <div class="device-quick-actions" style="margin-top:8px; display:flex; flex-wrap:wrap; gap:4px;">
                    <button class="btn btn-sm" style="background:#E1306C;font-size:11px;padding:4px 8px;" onclick="sendQuickTask(${d.id},'open_app',{package:'instagram'})" title="Abrir Instagram">📷 IG</button>
                    <button class="btn btn-sm" style="background:#000;font-size:11px;padding:4px 8px;" onclick="sendQuickTask(${d.id},'open_app',{package:'tiktok'})" title="Abrir TikTok">🎵 TT</button>
                    <button class="btn btn-sm" style="background:#1877F2;font-size:11px;padding:4px 8px;" onclick="sendQuickTask(${d.id},'open_app',{package:'facebook'})" title="Abrir Facebook">📘 FB</button>
                    <button class="btn btn-sm" style="background:#FF0000;font-size:11px;padding:4px 8px;" onclick="sendQuickTask(${d.id},'open_app',{package:'youtube'})" title="Abrir YouTube">▶️ YT</button>
                    <button class="btn btn-sm" style="background:#555;font-size:11px;padding:4px 8px;" onclick="sendQuickTask(${d.id},'go_home',{})" title="Ir a Home">🏠</button>
                    <button class="btn btn-sm" style="background:#555;font-size:11px;padding:4px 8px;" onclick="sendQuickTask(${d.id},'go_back',{})" title="Atrás">⬅️</button>
                    <button class="btn btn-sm" style="background:#0088cc;font-size:11px;padding:4px 8px;" onclick="sendQuickTask(${d.id},'list_apps',{})" title="Ver apps instaladas">📋</button>
                    <button class="btn btn-sm" style="background:#00bcd4;font-size:11px;padding:4px 8px;" onclick="sendQuickTask(${d.id},'a11y_status',{})" title="Estado del servicio">🔍</button>
                </div>
                <div style="margin-top:6px; display:flex; flex-wrap:wrap; gap:4px;">
                    <button class="btn btn-sm" style="background:#ff9800;font-size:11px;padding:4px 8px;" onclick="sendQuickTask(${d.id},'scroll_down',{})" title="Scroll abajo">⬇️ Scroll</button>
                    <button class="btn btn-sm" style="background:#9c27b0;font-size:11px;padding:4px 8px;" onclick="sendQuickTask(${d.id},'scan_buttons',{})" title="Escanear botones">🔎 Scan</button>
                    <button class="btn btn-sm" style="background:#e91e63;font-size:11px;padding:4px 8px;" onclick="sendQuickTask(${d.id},'social_like',{platform:'instagram'})" title="Dar Like">❤️ Like</button>
                    <button class="btn btn-sm" style="background:#4caf50;font-size:11px;padding:4px 8px;" onclick="sendQuickTask(${d.id},'social_follow',{platform:'instagram'})" title="Seguir">➕ Follow</button>
                </div>
                ` : ''}
                <div class="device-actions" style="margin-top:6px;">
                    <button class="btn btn-sm btn-red" onclick="deleteDevice(${d.id})">🗑️</button>
                </div>
            </div>
        `).join('') || '<div class="empty-state"><div class="icon">📱</div><p>No tienes dispositivos. Agrega uno y conecta la APK.</p></div>';
    } catch(e) { toast('Error cargando dispositivos', 'error'); }
}

async function submitDevice(e) {
    e.preventDefault();
    try {
        await api('/api/devices', 'POST', {
            device_name: document.getElementById('deviceName').value,
            device_model: document.getElementById('deviceModel').value
        });
        toast('Dispositivo agregado', 'success');
        closeModal('addDeviceModal');
        loadDevices();
    } catch(e) { toast(e.message, 'error'); }
}

function showScanResults(result) {
    const buttons = result.buttons || [];
    const app = result.app || 'unknown';
    const count = result.count || buttons.length;
    let html = `<div style="max-height:400px;overflow-y:auto;">
        <p style="color:#0ff;margin-bottom:8px;">App: <b>${app}</b> | Botones: <b>${count}</b></p>
        <table style="width:100%;font-size:12px;border-collapse:collapse;">
        <tr style="background:#1a1a2e;color:#0ff;">
            <th style="padding:4px;border:1px solid #333;">#</th>
            <th style="padding:4px;border:1px solid #333;">Desc</th>
            <th style="padding:4px;border:1px solid #333;">Texto</th>
            <th style="padding:4px;border:1px solid #333;">ID</th>
            <th style="padding:4px;border:1px solid #333;">Click</th>
            <th style="padding:4px;border:1px solid #333;">Pos</th>
        </tr>`;
    buttons.forEach((b, i) => {
        html += `<tr style="background:${i%2===0?'#0d0d1a':'#151530'};">
            <td style="padding:3px;border:1px solid #333;color:#fff;">${i+1}</td>
            <td style="padding:3px;border:1px solid #333;color:#ff0;word-break:break-all;">${b.desc||'-'}</td>
            <td style="padding:3px;border:1px solid #333;color:#ccc;word-break:break-all;">${b.txt||'-'}</td>
            <td style="padding:3px;border:1px solid #333;color:#888;font-size:10px;word-break:break-all;">${b.id||'-'}</td>
            <td style="padding:3px;border:1px solid #333;color:${b.click==='true'?'#0f0':'#f00'};">${b.click}</td>
            <td style="padding:3px;border:1px solid #333;color:#aaa;">${b.b||'-'}</td>
        </tr>`;
    });
    html += '</table></div>';

    // Crear modal
    let modal = document.getElementById('scanResultModal');
    if (!modal) {
        modal = document.createElement('div');
        modal.id = 'scanResultModal';
        modal.style.cssText = 'position:fixed;top:0;left:0;width:100%;height:100%;background:rgba(0,0,0,0.8);display:flex;align-items:center;justify-content:center;z-index:9999;';
        document.body.appendChild(modal);
    }
    modal.innerHTML = `<div style="background:#0d0d1a;border:1px solid #0ff;border-radius:12px;padding:20px;max-width:700px;width:90%;max-height:80vh;overflow:auto;">
        <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px;">
            <h3 style="color:#0ff;margin:0;">🔎 Scan Buttons Result</h3>
            <button onclick="document.getElementById('scanResultModal').style.display='none'" style="background:#f00;border:none;color:#fff;padding:4px 10px;border-radius:6px;cursor:pointer;">✕</button>
        </div>
        ${html}
    </div>`;
    modal.style.display = 'flex';
}

async function sendQuickTask(deviceId, action, params) {
    try {
        toast(`Enviando: ${action}...`, 'info');
        const res = await api(`/api/devices/${deviceId}/task`, 'POST', {
            task_type: action,
            platform: params.platform || 'system',
            parameters: JSON.stringify(params)
        });
        if (res.sent_to_device) {
            toast(`✅ ${action} enviado`, 'success');
        } else {
            toast('⚠️ Dispositivo no conectado', 'error');
        }
    } catch(e) { toast(typeof e === 'string' ? e : (e.message || e.detail || 'Error al enviar'), 'error'); }
}

async function deleteDevice(id) {
    if (!confirm('¿Eliminar este dispositivo?')) return;
    try {
        await api(`/api/devices/${id}`, 'DELETE');
        toast('Dispositivo eliminado', 'success');
        loadDevices();
    } catch(e) { toast(e.message, 'error'); }
}

// ==================== MARKETPLACE ====================
function showMarketplaceTab(tab) {
    document.querySelectorAll('.tab-item').forEach(t => t.classList.remove('active'));
    event.target.classList.add('active');

    document.getElementById('mp-browse').style.display = tab === 'browse' ? 'block' : 'none';
    document.getElementById('mp-my-listings').style.display = tab === 'my-listings' ? 'block' : 'none';
    document.getElementById('mp-my-rentals').style.display = tab === 'my-rentals' ? 'block' : 'none';

    if (tab === 'browse') loadMarketplace();
    if (tab === 'my-listings') loadMyListings();
    if (tab === 'my-rentals') loadMyRentals();
}

async function loadMarketplace() {
    try {
        const listings = await api('/api/marketplace');
        const grid = document.getElementById('marketplaceGrid');
        grid.innerHTML = listings.map(l => `
            <div class="marketplace-card">
                <div class="mp-title">${l.title}</div>
                <div class="mp-owner">👤 ${l.owner} · ${l.device_model || 'Dispositivo'}</div>
                ${l.description ? `<p style="font-size:13px; color:var(--text-secondary); margin-bottom:10px;">${l.description}</p>` : ''}
                <div class="mp-prices">
                    <div class="mp-price">$${l.price_per_hour.toFixed(2)} <span>/hora</span></div>
                    <div class="mp-price">$${l.price_per_day.toFixed(2)} <span>/día</span></div>
                </div>
                <div class="mp-platforms">
                    ${(l.platforms_supported || '').split(',').map(p => p.trim()).filter(p=>p).map(p => `<span class="mp-tag">${p}</span>`).join('')}
                </div>
                <div style="display:flex; justify-content:space-between; align-items:center;">
                    <span style="font-size:12px; color:var(--text-muted);">
                        ${l.device_online ? '🟢 Online' : '🔴 Offline'} · ${l.total_rentals} alquileres
                    </span>
                    <button class="btn btn-sm btn-purple" onclick="openRentModal(${l.id}, '${l.title}', ${l.price_per_hour})">Alquilar</button>
                </div>
            </div>
        `).join('') || '<div class="empty-state"><div class="icon">🔗</div><p>No hay dispositivos disponibles en el marketplace</p></div>';
    } catch(e) { toast('Error cargando marketplace', 'error'); }
}

function openRentModal(listingId, title, priceHour) {
    currentRentPrice = priceHour;
    document.getElementById('rentListingId').value = listingId;
    document.getElementById('rentInfo').innerHTML = `
        <div style="margin-bottom:15px; padding:12px; background:var(--bg-input); border-radius:8px;">
            <div style="font-weight:600;">${title}</div>
            <div style="color:var(--neon-green); font-family:'Orbitron',monospace;">$${priceHour.toFixed(2)} / hora</div>
        </div>
    `;
    const hoursInput = document.getElementById('rentHours');
    hoursInput.value = 1;
    hoursInput.oninput = () => {
        document.getElementById('rentTotal').textContent = `$${(parseInt(hoursInput.value) * currentRentPrice).toFixed(2)}`;
    };
    hoursInput.oninput();
    openModal('rentModal');
}

async function submitRent(e) {
    e.preventDefault();
    try {
        const data = await api('/api/marketplace/rent', 'POST', {
            listing_id: parseInt(document.getElementById('rentListingId').value),
            hours: parseInt(document.getElementById('rentHours').value)
        });
        toast(`Alquiler confirmado — $${data.total_cost.toFixed(2)}`, 'success');
        USER.balance = data.balance;
        localStorage.setItem('poxai_user', JSON.stringify(USER));
        document.getElementById('balanceAmount').textContent = `$${data.balance.toFixed(2)}`;
        closeModal('rentModal');
        loadMarketplace();
    } catch(e) { toast(e.message, 'error'); }
}

async function loadMyListings() {
    try {
        const listings = await api('/api/marketplace/my-listings');
        document.getElementById('myListingsGrid').innerHTML = listings.map(l => `
            <div class="marketplace-card">
                <div class="mp-title">${l.title}</div>
                <div class="mp-prices">
                    <div class="mp-price">$${l.price_per_hour.toFixed(2)} <span>/hora</span></div>
                    <div class="mp-price">$${l.price_per_day.toFixed(2)} <span>/día</span></div>
                </div>
                <div style="display:flex; justify-content:space-between; align-items:center;">
                    <span class="badge badge-${l.status}">${l.status}</span>
                    <span style="font-size:12px; color:var(--text-muted);">${l.total_rentals} alquileres</span>
                </div>
            </div>
        `).join('') || '<div class="empty-state"><p>No tienes publicaciones</p></div>';

        // Populate device selector for new listing
        const devices = await api('/api/devices');
        document.getElementById('listingDevice').innerHTML = devices.map(d =>
            `<option value="${d.id}">${d.device_name} (${d.device_model || 'N/A'})</option>`
        ).join('');
    } catch(e) { toast('Error', 'error'); }
}

async function submitListing(e) {
    e.preventDefault();
    try {
        await api('/api/marketplace', 'POST', {
            device_id: parseInt(document.getElementById('listingDevice').value),
            title: document.getElementById('listingTitle').value,
            description: document.getElementById('listingDesc').value,
            price_per_hour: parseFloat(document.getElementById('listingPriceHour').value),
            price_per_day: parseFloat(document.getElementById('listingPriceDay').value),
            platforms_supported: document.getElementById('listingPlatforms').value
        });
        toast('Publicación creada', 'success');
        closeModal('createListingModal');
        loadMyListings();
    } catch(e) { toast(e.message, 'error'); }
}

async function loadMyRentals() {
    try {
        const rentals = await api('/api/marketplace/my-rentals');
        document.getElementById('myRentalsTable').innerHTML = rentals.map(r => `
            <tr>
                <td>${r.listing_title}</td>
                <td>$${r.total_cost.toFixed(2)}</td>
                <td><span class="badge badge-${r.status === 'active' ? 'online' : 'completed'}">${r.status}</span></td>
                <td>${new Date(r.start_time).toLocaleString()}</td>
            </tr>
        `).join('') || '<tr><td colspan="4" style="text-align:center; color:var(--text-muted)">Sin alquileres</td></tr>';
    } catch(e) {}
}

// ==================== TRANSACTIONS ====================
async function loadTransactions() {
    try {
        const txs = await api('/api/transactions');
        document.getElementById('transactionsTable').innerHTML = txs.map(t => `
            <tr>
                <td>#${t.id}</td>
                <td><span class="badge badge-${t.type === 'deposit' ? 'completed' : t.type === 'earning' ? 'online' : 'pending'}">${t.type}</span></td>
                <td style="color: ${t.amount >= 0 ? 'var(--neon-green)' : 'var(--neon-red)'}; font-family:'Orbitron',monospace;">
                    ${t.amount >= 0 ? '+' : ''}$${t.amount.toFixed(2)}
                </td>
                <td>${t.description || ''}</td>
                <td style="font-family:'Orbitron',monospace;">$${t.balance_after.toFixed(2)}</td>
                <td>${new Date(t.created_at).toLocaleString()}</td>
            </tr>
        `).join('') || '<tr><td colspan="6" style="text-align:center; color:var(--text-muted)">Sin transacciones</td></tr>';
    } catch(e) {}
}

// ==================== ADMIN ====================
async function loadAdminUsers() {
    try {
        const users = await api('/api/admin/users');
        document.getElementById('adminUsersTable').innerHTML = users.map(u => `
            <tr>
                <td>${u.id}</td>
                <td>${u.username}</td>
                <td>${u.email}</td>
                <td><span class="badge badge-${u.role === 'admin' ? 'processing' : 'completed'}">${u.role}</span></td>
                <td style="font-family:'Orbitron',monospace; color:var(--neon-green);">$${u.balance.toFixed(2)}</td>
                <td><span class="badge badge-${u.is_active ? 'online' : 'offline'}">${u.is_active ? 'Activo' : 'Inactivo'}</span></td>
                <td>
                    <button class="btn btn-sm ${u.is_active ? 'btn-red' : 'btn-green'}" onclick="toggleUser(${u.id})">
                        ${u.is_active ? 'Desactivar' : 'Activar'}
                    </button>
                </td>
            </tr>
        `).join('');
    } catch(e) { toast('Error cargando usuarios', 'error'); }
}

async function submitCreateUser(e) {
    e.preventDefault();
    try {
        await api('/api/admin/users', 'POST', {
            username: document.getElementById('newUsername').value,
            email: document.getElementById('newEmail').value,
            password: document.getElementById('newPassword').value,
            role: document.getElementById('newRole').value
        });
        toast('Usuario creado', 'success');
        closeModal('createUserModal');
        loadAdminUsers();
    } catch(e) { toast(e.message, 'error'); }
}

async function submitAddBalance(e) {
    e.preventDefault();
    try {
        const data = await api('/api/admin/balance', 'POST', {
            user_id: parseInt(document.getElementById('balanceUserId').value),
            amount: parseFloat(document.getElementById('balanceAmount').value),
            description: document.getElementById('balanceDesc').value
        });
        toast(data.message, 'success');
        closeModal('addBalanceModal');
        loadAdminUsers();
    } catch(e) { toast(e.message, 'error'); }
}

async function toggleUser(userId) {
    try {
        const data = await api(`/api/admin/users/${userId}/toggle`, 'PUT');
        toast(data.message, 'success');
        loadAdminUsers();
    } catch(e) { toast(e.message, 'error'); }
}

async function loadAdminOrders() {
    try {
        const orders = await api('/api/admin/orders');
        document.getElementById('adminOrdersTable').innerHTML = orders.map(o => `
            <tr>
                <td>#${o.id}</td>
                <td>${o.user}</td>
                <td>${o.service_name}</td>
                <td style="max-width:150px; overflow:hidden; text-overflow:ellipsis;">${o.target_url}</td>
                <td>${o.quantity.toLocaleString()}</td>
                <td>$${o.total_price.toFixed(2)}</td>
                <td>${o.progress}%</td>
                <td><span class="badge badge-${o.status}">${o.status}</span></td>
                <td>
                    <select onchange="updateOrderStatus(${o.id}, this.value)" style="background:var(--bg-input); color:var(--text-primary); border:1px solid var(--border-color); border-radius:4px; padding:4px;">
                        <option value="pending" ${o.status==='pending'?'selected':''}>Pending</option>
                        <option value="processing" ${o.status==='processing'?'selected':''}>Processing</option>
                        <option value="in_progress" ${o.status==='in_progress'?'selected':''}>In Progress</option>
                        <option value="completed" ${o.status==='completed'?'selected':''}>Completed</option>
                        <option value="failed" ${o.status==='failed'?'selected':''}>Failed</option>
                        <option value="cancelled" ${o.status==='cancelled'?'selected':''}>Cancelled</option>
                    </select>
                </td>
            </tr>
        `).join('') || '<tr><td colspan="9" style="text-align:center; color:var(--text-muted)">Sin pedidos</td></tr>';
    } catch(e) { toast('Error', 'error'); }
}

async function updateOrderStatus(orderId, status) {
    try {
        await api(`/api/admin/orders/${orderId}/status?status=${status}`, 'PUT');
        toast('Estado actualizado', 'success');
    } catch(e) { toast(e.message, 'error'); }
}

async function loadAdminServices() {
    try {
        const services = await api('/api/services');
        document.getElementById('adminServicesTable').innerHTML = services.map(s => `
            <tr>
                <td>${s.id}</td>
                <td>${s.name}</td>
                <td>${s.platform}</td>
                <td>${s.category}</td>
                <td style="font-family:'Orbitron',monospace; color:var(--neon-green);">$${s.price_per_1000.toFixed(2)}</td>
                <td>${s.min_quantity}</td>
                <td>${s.max_quantity.toLocaleString()}</td>
                <td><span class="badge badge-online">Activo</span></td>
                <td>
                    <button class="btn btn-sm btn-red" onclick="deleteService(${s.id})">🗑️</button>
                </td>
            </tr>
        `).join('');
    } catch(e) {}
}

async function submitCreateService(e) {
    e.preventDefault();
    try {
        await api('/api/services', 'POST', {
            name: document.getElementById('svcName').value,
            platform: document.getElementById('svcPlatform').value,
            category: document.getElementById('svcCategory').value,
            price_per_1000: parseFloat(document.getElementById('svcPrice').value),
            min_quantity: parseInt(document.getElementById('svcMin').value),
            max_quantity: parseInt(document.getElementById('svcMax').value)
        });
        toast('Servicio creado', 'success');
        closeModal('createServiceModal');
        loadAdminServices();
    } catch(e) { toast(e.message, 'error'); }
}

async function deleteService(id) {
    if (!confirm('¿Desactivar este servicio?')) return;
    try {
        await api(`/api/services/${id}`, 'DELETE');
        toast('Servicio desactivado', 'success');
        loadAdminServices();
    } catch(e) { toast(e.message, 'error'); }
}

// ==================== LOGOUT ====================
function logout() {
    localStorage.removeItem('poxai_token');
    localStorage.removeItem('poxai_user');
    window.location.href = 'login.html';
}

// ==================== AUTO REFRESH ====================
setInterval(() => {
    const activeSection = document.querySelector('.section.active');
    if (activeSection) {
        const id = activeSection.id.replace('section-', '');
        if (id === 'dashboard') loadDashboard();
    }
}, 15000);


// ==================== CHAT EN TIEMPO REAL ====================
let chatWs = null;
let chatConnected = false;
let chatRetries = 0;
const MAX_CHAT_RETRIES = 5;

function initChat() {
    if (chatWs && chatWs.readyState === WebSocket.OPEN) return;
    if (chatRetries >= MAX_CHAT_RETRIES) {
        const container = document.getElementById('chatMessages');
        container.innerHTML = '<div class="chat-welcome"><p>❌ No se pudo conectar al chat después de varios intentos. Recarga la página.</p></div>';
        return;
    }

    const token = localStorage.getItem('poxai_token');
    if (!token) return;

    const wsProtocol = location.protocol === 'https:' ? 'wss:' : 'ws:';
    chatWs = new WebSocket(`${wsProtocol}//${location.host}/ws/chat/${token}`);

    chatWs.onopen = () => {
        chatConnected = true;
        chatRetries = 0;
        document.getElementById('chatMessages').innerHTML = '';
    };

    chatWs.onmessage = (e) => {
        const data = JSON.parse(e.data);
        const container = document.getElementById('chatMessages');
        const currentUser = JSON.parse(localStorage.getItem('poxai_user') || '{}');

        // Actualizar contador de online
        if (data.online !== undefined) {
            document.getElementById('onlineCount').textContent = data.online;
            const badge = document.getElementById('chatBadge');
            badge.textContent = data.online;
            badge.style.display = data.online > 0 ? 'inline' : 'none';
        }

        if (data.type === 'history') {
            container.innerHTML = '';
            data.messages.forEach(msg => renderChatMessage(msg, currentUser.username));
        } else if (data.type === 'message') {
            renderChatMessage(data, currentUser.username);
        } else if (data.type === 'system') {
            container.innerHTML += `<div class="chat-msg-system">⚡ ${data.message} — ${data.timestamp}</div>`;
        }

        container.scrollTop = container.scrollHeight;
    };

    chatWs.onerror = (err) => {
        console.error('[Chat] WebSocket error:', err);
        const container = document.getElementById('chatMessages');
        container.innerHTML = '<div class="chat-welcome"><p>❌ Error de conexión al chat. Reintentando...</p></div>';
    };

    chatWs.onclose = (e) => {
        chatConnected = false;
        console.log('[Chat] Desconectado, código:', e.code);
        if (e.code === 4001) {
            // Token expirado o inválido - redirigir al login
            localStorage.removeItem('poxai_token');
            localStorage.removeItem('poxai_user');
            window.location.href = 'login.html?expired=1';
            return;
        }
        chatRetries++;
        setTimeout(initChat, 3000);
    };
}

function renderChatMessage(msg, myUsername) {
    const container = document.getElementById('chatMessages');
    const isOwn = msg.username === myUsername;
    container.innerHTML += `
        <div class="chat-msg ${isOwn ? 'own' : 'other'}">
            <div class="chat-msg-header">
                <span class="chat-msg-user">${msg.username}</span>
                <span class="chat-msg-time">${msg.timestamp}</span>
            </div>
            <div class="chat-msg-bubble">${escapeHtml(msg.message)}</div>
        </div>
    `;
}

function escapeHtml(text) {
    const div = document.createElement('div');
    div.textContent = text;
    return div.innerHTML;
}

function sendChat() {
    const input = document.getElementById('chatInput');
    const text = input.value.trim();
    if (!text || !chatWs || chatWs.readyState !== WebSocket.OPEN) return;
    chatWs.send(text);
    input.value = '';
    input.focus();
}

// Iniciar chat al cargar
initChat();
