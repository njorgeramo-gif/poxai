from fastapi import FastAPI, Depends, HTTPException, WebSocket, WebSocketDisconnect, Query, UploadFile, File
from fastapi.staticfiles import StaticFiles
from sqlalchemy.orm import Session
from sqlalchemy import func, desc
from datetime import datetime
from typing import Optional, List
from pydantic import BaseModel
import json
import asyncio
import io

from config import APP_NAME, APP_VERSION, ADMIN_USER, ADMIN_PASS, ADMIN_EMAIL, SECRET_KEY, ALGORITHM
from fastapi.security import HTTPBearer, HTTPAuthorizationCredentials
from fastapi.responses import FileResponse, JSONResponse, StreamingResponse
from models import (
    init_db, get_db, User, Service, Order, Device, DeviceTask,
    MarketplaceListing, MarketplaceRental, Transaction, ActivityLog,
    ApkRelease, Automation, OrderStatus, DeviceStatus, MarketplaceStatus
)
from auth import (
    hash_password, verify_password, create_token, generate_api_key,
    get_current_user, get_admin_user, get_user_by_api_key
)

app = FastAPI(title=APP_NAME, version=APP_VERSION)


# ==================== SCHEMAS ====================
class LoginRequest(BaseModel):
    username: str
    password: str

class RegisterRequest(BaseModel):
    username: str
    email: str
    password: str

class CreateServiceRequest(BaseModel):
    name: str
    platform: str
    category: str
    description: Optional[str] = None
    price_per_1000: float
    min_quantity: int = 100
    max_quantity: int = 100000
    avg_time_minutes: int = 60

class CreateOrderRequest(BaseModel):
    service_id: int
    target_url: str
    quantity: int

class AddDeviceRequest(BaseModel):
    device_name: str
    device_model: Optional[str] = None

class CreateListingRequest(BaseModel):
    device_id: int
    title: str
    description: Optional[str] = None
    price_per_hour: float
    price_per_day: float
    platforms_supported: Optional[str] = None

class RentDeviceRequest(BaseModel):
    listing_id: int
    hours: int = 1

class AddBalanceRequest(BaseModel):
    user_id: int
    amount: float
    description: Optional[str] = "Recarga de saldo"

class CreateTaskRequest(BaseModel):
    task_type: str
    platform: str
    parameters: Optional[str] = None
    device_id: Optional[int] = None  # Opcional - se toma del path

class UpdateServiceRequest(BaseModel):
    name: Optional[str] = None
    price_per_1000: Optional[float] = None
    min_quantity: Optional[int] = None
    max_quantity: Optional[int] = None
    is_active: Optional[bool] = None

class AdminCreateUserRequest(BaseModel):
    username: str
    email: str
    password: str
    role: str = "user"
    balance: float = 0.0

class CreateAutomationRequest(BaseModel):
    name: str
    action_type: str  # social_like, social_follow, social_comment, social_share, social_view
    platform: str
    target_url: Optional[str] = None
    quantity: int = 1
    interval_seconds: int = 60
    device_ids: str = "all"
    comment_text: Optional[str] = None
    total_executions: int = 0  # 0 = infinito
    assigned_user_id: Optional[int] = None  # null = todos, o ID del usuario asignado

class UpdateAutomationRequest(BaseModel):
    name: Optional[str] = None
    action_type: Optional[str] = None
    platform: Optional[str] = None
    target_url: Optional[str] = None
    quantity: Optional[int] = None
    interval_seconds: Optional[int] = None
    device_ids: Optional[str] = None
    comment_text: Optional[str] = None
    total_executions: Optional[int] = None
    assigned_user_id: Optional[int] = None
    status: Optional[str] = None


# ==================== WEBSOCKET MANAGERS ====================
class DeviceConnectionManager:
    def __init__(self):
        self.active_connections: dict = {}  # device_id -> websocket

    async def connect(self, device_id: int, websocket: WebSocket):
        await websocket.accept()
        self.active_connections[device_id] = websocket

    def disconnect(self, device_id: int):
        self.active_connections.pop(device_id, None)

    async def send_task(self, device_id: int, task: dict):
        ws = self.active_connections.get(device_id)
        print(f"[TASK] send_task device_id={device_id}, connections={list(self.active_connections.keys())}, ws={'YES' if ws else 'NO'}")
        print(f"[TASK] payload: {task}")
        if ws:
            try:
                await ws.send_json(task)
                print(f"[TASK] ✅ Enviado exitosamente a device {device_id}")
                return True
            except Exception as e:
                print(f"[TASK] ❌ Error enviando: {e}")
                self.active_connections.pop(device_id, None)
                return False
        return False

    def is_online(self, device_id: int) -> bool:
        return device_id in self.active_connections


class DashboardManager:
    def __init__(self):
        self.connections: list = []

    async def connect(self, websocket: WebSocket):
        await websocket.accept()
        self.connections.append(websocket)

    def disconnect(self, websocket: WebSocket):
        if websocket in self.connections:
            self.connections.remove(websocket)

    async def broadcast(self, message: dict):
        dead = []
        for ws in self.connections:
            try:
                await ws.send_json(message)
            except:
                dead.append(ws)
        for ws in dead:
            self.connections.remove(ws)


class ChatManager:
    def __init__(self):
        self.connections: dict = {}  # {websocket: username}
        self.messages: list = []  # historial reciente

    async def connect(self, websocket: WebSocket, username: str):
        await websocket.accept()
        self.connections[websocket] = username
        # Enviar historial reciente
        await websocket.send_json({
            "type": "history",
            "messages": self.messages[-50:],
            "online": len(self.connections)
        })
        # Notificar a todos
        await self.broadcast({
            "type": "system",
            "message": f"{username} se ha conectado",
            "online": len(self.connections),
            "timestamp": datetime.now().strftime("%H:%M")
        })

    async def disconnect(self, websocket: WebSocket):
        username = self.connections.pop(websocket, "Usuario")
        await self.broadcast({
            "type": "system",
            "message": f"{username} se ha desconectado",
            "online": len(self.connections),
            "timestamp": datetime.now().strftime("%H:%M")
        })

    async def broadcast(self, message: dict):
        dead = []
        for ws in self.connections:
            try:
                await ws.send_json(message)
            except:
                dead.append(ws)
        for ws in dead:
            self.connections.pop(ws, None)

    async def send_message(self, websocket: WebSocket, text: str):
        username = self.connections.get(websocket, "Usuario")
        msg = {
            "type": "message",
            "username": username,
            "message": text,
            "timestamp": datetime.now().strftime("%H:%M"),
            "online": len(self.connections)
        }
        self.messages.append(msg)
        if len(self.messages) > 100:
            self.messages = self.messages[-100:]
        await self.broadcast(msg)


device_manager = DeviceConnectionManager()
dashboard_manager = DashboardManager()
chat_manager = ChatManager()


# ==================== STARTUP ====================
# ==================== AUTOMATION SCHEDULER ====================
async def automation_scheduler():
    """Background task que ejecuta automatizaciones activas"""
    print("[SCHEDULER] Motor de automatizaciones iniciado")
    while True:
        try:
            db = next(get_db())
            active_autos = db.query(Automation).filter(Automation.status == "running").all()

            for auto in active_autos:
                now = datetime.utcnow()

                # Verificar si ya es hora de ejecutar
                if auto.last_executed:
                    elapsed = (now - auto.last_executed).total_seconds()
                    if elapsed < auto.interval_seconds:
                        continue

                # Verificar si ya completó el total
                if auto.total_executions > 0 and auto.progress >= auto.total_executions:
                    auto.status = "completed"
                    db.commit()
                    print(f"[SCHEDULER] Automatización '{auto.name}' completada ({auto.progress}/{auto.total_executions})")
                    continue

                # Obtener dispositivos objetivo
                if auto.device_ids == "all":
                    devices = db.query(Device).filter(Device.owner_id == auto.user_id).all()
                else:
                    device_id_list = [int(d) for d in auto.device_ids.split(",") if d.strip()]
                    devices = db.query(Device).filter(
                        Device.id.in_(device_id_list),
                        Device.owner_id == auto.user_id
                    ).all()

                # Enviar tarea a cada dispositivo online
                sent_count = 0
                for device in devices:
                    if not device_manager.is_online(device.id):
                        continue

                    task_params = {"platform": auto.platform}
                    if auto.target_url:
                        task_params["target_url"] = auto.target_url
                    if auto.comment_text and auto.action_type == "social_comment":
                        task_params["comment_text"] = auto.comment_text
                    task_params["quantity"] = auto.quantity

                    # Registrar la tarea en DB
                    task = DeviceTask(
                        device_id=device.id,
                        task_type=auto.action_type,
                        platform=auto.platform,
                        parameters=json.dumps(task_params)
                    )
                    db.add(task)
                    db.commit()
                    db.refresh(task)

                    # Enviar por WebSocket
                    success = await device_manager.send_task(device.id, {
                        "type": "task",
                        "action": auto.action_type,
                        "task_id": task.id,
                        "params": task_params
                    })

                    if success:
                        sent_count += 1
                        print(f"[SCHEDULER] Tarea '{auto.action_type}' enviada a device {device.id} (auto: {auto.name})")

                if sent_count > 0:
                    auto.progress += 1
                    auto.last_executed = now
                    db.commit()

            db.close()
        except Exception as e:
            print(f"[SCHEDULER] Error: {e}")

        await asyncio.sleep(5)  # Revisar cada 5 segundos


@app.on_event("startup")
async def startup():
    init_db()
    # Migración: crear tabla automations si no existe
    from sqlalchemy import text, inspect
    from models import engine
    inspector = inspect(engine)
    existing_tables = inspector.get_table_names()
    if "automations" not in existing_tables:
        from models import Base
        Automation.__table__.create(engine, checkfirst=True)
        print("[PoxAI] Tabla 'automations' creada")
    else:
        # Verificar si falta la columna assigned_user_id
        columns = [c["name"] for c in inspector.get_columns("automations")]
        if "assigned_user_id" not in columns:
            with engine.connect() as conn:
                conn.execute(text("ALTER TABLE automations ADD COLUMN assigned_user_id INTEGER REFERENCES users(id)"))
                conn.commit()
            print("[PoxAI] Columna 'assigned_user_id' agregada a automations")

    db = next(get_db())
    admin = db.query(User).filter(User.username == ADMIN_USER).first()
    if not admin:
        admin = User(
            username=ADMIN_USER,
            email=ADMIN_EMAIL,
            password_hash=hash_password(ADMIN_PASS),
            role="admin",
            balance=0.0,
            api_key=generate_api_key()
        )
        db.add(admin)
        db.commit()
        print(f"[PoxAI] Admin creado: {ADMIN_USER}")

    # Crear servicios de ejemplo
    if db.query(Service).count() == 0:
        sample_services = [
            Service(name="Seguidores Instagram", platform="instagram", category="followers", price_per_1000=5.0, min_quantity=100, max_quantity=50000, avg_time_minutes=120),
            Service(name="Likes Instagram", platform="instagram", category="likes", price_per_1000=3.0, min_quantity=50, max_quantity=20000, avg_time_minutes=30),
            Service(name="Vistas Instagram Reels", platform="instagram", category="views", price_per_1000=1.5, min_quantity=100, max_quantity=100000, avg_time_minutes=60),
            Service(name="Seguidores TikTok", platform="tiktok", category="followers", price_per_1000=6.0, min_quantity=100, max_quantity=50000, avg_time_minutes=180),
            Service(name="Likes TikTok", platform="tiktok", category="likes", price_per_1000=2.5, min_quantity=50, max_quantity=50000, avg_time_minutes=30),
            Service(name="Vistas TikTok", platform="tiktok", category="views", price_per_1000=1.0, min_quantity=500, max_quantity=500000, avg_time_minutes=60),
            Service(name="Seguidores Facebook", platform="facebook", category="followers", price_per_1000=7.0, min_quantity=100, max_quantity=30000, avg_time_minutes=240),
            Service(name="Likes Facebook Post", platform="facebook", category="likes", price_per_1000=3.5, min_quantity=50, max_quantity=20000, avg_time_minutes=60),
            Service(name="Vistas Facebook Video", platform="facebook", category="views", price_per_1000=2.0, min_quantity=100, max_quantity=100000, avg_time_minutes=60),
            Service(name="Suscriptores YouTube", platform="youtube", category="followers", price_per_1000=15.0, min_quantity=50, max_quantity=10000, avg_time_minutes=360),
            Service(name="Vistas YouTube", platform="youtube", category="views", price_per_1000=5.0, min_quantity=100, max_quantity=100000, avg_time_minutes=120),
            Service(name="Likes YouTube", platform="youtube", category="likes", price_per_1000=8.0, min_quantity=50, max_quantity=20000, avg_time_minutes=60),
            Service(name="Seguidores Twitter/X", platform="twitter", category="followers", price_per_1000=8.0, min_quantity=100, max_quantity=20000, avg_time_minutes=180),
            Service(name="Likes Twitter/X", platform="twitter", category="likes", price_per_1000=4.0, min_quantity=50, max_quantity=10000, avg_time_minutes=30),
            Service(name="Miembros Telegram", platform="telegram", category="followers", price_per_1000=10.0, min_quantity=100, max_quantity=50000, avg_time_minutes=120),
            Service(name="Vistas Telegram Post", platform="telegram", category="views", price_per_1000=1.5, min_quantity=100, max_quantity=100000, avg_time_minutes=30),
        ]
        db.add_all(sample_services)
        db.commit()
        print(f"[PoxAI] {len(sample_services)} servicios de ejemplo creados")
    db.close()

    # Iniciar motor de automatizaciones
    asyncio.create_task(automation_scheduler())
    print("[PoxAI] Motor de automatizaciones iniciado")


# ==================== AUTH ENDPOINTS ====================
# Registro público eliminado - solo el admin crea usuarios


@app.get("/api/debug-token")
async def debug_token(credentials: HTTPAuthorizationCredentials = Depends(HTTPBearer()), db: Session = Depends(get_db)):
    """Endpoint temporal para debug de tokens"""
    from jose import jwt as jose_jwt
    token = credentials.credentials
    try:
        payload = jose_jwt.decode(token, SECRET_KEY, algorithms=[ALGORITHM])
        user = db.query(User).filter(User.id == int(payload.get("sub"))).first()
        return {
            "token_ok": True,
            "payload": payload,
            "user_found": user is not None,
            "username": user.username if user else None
        }
    except Exception as e:
        return {"token_ok": False, "error": str(e)}


@app.post("/api/login")
async def login(req: LoginRequest, db: Session = Depends(get_db)):
    user = db.query(User).filter(User.username == req.username).first()
    if not user or not verify_password(req.password, user.password_hash):
        raise HTTPException(401, "Credenciales incorrectas")
    if not user.is_active:
        raise HTTPException(403, "Cuenta desactivada")

    user.last_login = datetime.utcnow()
    db.commit()

    token = create_token({"sub": str(user.id)})
    return {
        "token": token,
        "user": {
            "id": user.id,
            "username": user.username,
            "email": user.email,
            "role": user.role,
            "balance": user.balance,
            "api_key": user.api_key
        }
    }


@app.get("/api/me")
async def get_me(user: User = Depends(get_current_user)):
    return {
        "id": user.id,
        "username": user.username,
        "email": user.email,
        "role": user.role,
        "balance": user.balance,
        "api_key": user.api_key,
        "is_active": user.is_active,
        "created_at": str(user.created_at)
    }


# ==================== SERVICES ENDPOINTS ====================
@app.get("/api/services")
async def list_services(
    platform: Optional[str] = None,
    category: Optional[str] = None,
    db: Session = Depends(get_db)
):
    q = db.query(Service).filter(Service.is_active == True)
    if platform:
        q = q.filter(Service.platform == platform)
    if category:
        q = q.filter(Service.category == category)
    services = q.all()
    return [{
        "id": s.id, "name": s.name, "platform": s.platform,
        "category": s.category, "description": s.description,
        "price_per_1000": s.price_per_1000, "min_quantity": s.min_quantity,
        "max_quantity": s.max_quantity, "avg_time_minutes": s.avg_time_minutes
    } for s in services]


@app.post("/api/services")
async def create_service(req: CreateServiceRequest, admin: User = Depends(get_admin_user), db: Session = Depends(get_db)):
    service = Service(**req.dict())
    db.add(service)
    db.commit()
    db.refresh(service)
    return {"id": service.id, "message": "Servicio creado"}


@app.put("/api/services/{service_id}")
async def update_service(service_id: int, req: UpdateServiceRequest, admin: User = Depends(get_admin_user), db: Session = Depends(get_db)):
    service = db.query(Service).filter(Service.id == service_id).first()
    if not service:
        raise HTTPException(404, "Servicio no encontrado")
    for key, val in req.dict(exclude_none=True).items():
        setattr(service, key, val)
    db.commit()
    return {"message": "Servicio actualizado"}


@app.delete("/api/services/{service_id}")
async def delete_service(service_id: int, admin: User = Depends(get_admin_user), db: Session = Depends(get_db)):
    service = db.query(Service).filter(Service.id == service_id).first()
    if not service:
        raise HTTPException(404, "Servicio no encontrado")
    service.is_active = False
    db.commit()
    return {"message": "Servicio desactivado"}


# ==================== ORDERS ENDPOINTS ====================
@app.post("/api/orders")
async def create_order(req: CreateOrderRequest, user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    service = db.query(Service).filter(Service.id == req.service_id, Service.is_active == True).first()
    if not service:
        raise HTTPException(404, "Servicio no encontrado")
    if req.quantity < service.min_quantity or req.quantity > service.max_quantity:
        raise HTTPException(400, f"Cantidad debe ser entre {service.min_quantity} y {service.max_quantity}")

    total_price = (req.quantity / 1000) * service.price_per_1000
    if user.balance < total_price:
        raise HTTPException(400, f"Saldo insuficiente. Necesitas ${total_price:.2f}, tienes ${user.balance:.2f}")

    # Descontar saldo
    user.balance -= total_price

    order = Order(
        user_id=user.id,
        service_id=req.service_id,
        target_url=req.target_url,
        quantity=req.quantity,
        total_price=total_price
    )
    db.add(order)

    # Registrar transacción
    tx = Transaction(
        user_id=user.id,
        type="purchase",
        amount=-total_price,
        description=f"Pedido: {service.name} x{req.quantity}",
        balance_after=user.balance
    )
    db.add(tx)
    db.commit()
    db.refresh(order)

    return {"id": order.id, "total_price": total_price, "status": order.status, "balance": user.balance}


@app.get("/api/orders")
async def list_orders(user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    if user.role == "admin":
        orders = db.query(Order).order_by(desc(Order.created_at)).limit(100).all()
    else:
        orders = db.query(Order).filter(Order.user_id == user.id).order_by(desc(Order.created_at)).all()

    result = []
    for o in orders:
        service = db.query(Service).filter(Service.id == o.service_id).first()
        result.append({
            "id": o.id, "service_name": service.name if service else "N/A",
            "platform": service.platform if service else "N/A",
            "target_url": o.target_url, "quantity": o.quantity,
            "total_price": o.total_price, "status": o.status,
            "progress": o.progress, "created_at": str(o.created_at)
        })
    return result


@app.get("/api/orders/{order_id}")
async def get_order(order_id: int, user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    order = db.query(Order).filter(Order.id == order_id).first()
    if not order:
        raise HTTPException(404, "Pedido no encontrado")
    if user.role != "admin" and order.user_id != user.id:
        raise HTTPException(403, "No autorizado")
    service = db.query(Service).filter(Service.id == order.service_id).first()
    return {
        "id": order.id, "service_name": service.name if service else "N/A",
        "platform": service.platform if service else "N/A",
        "target_url": order.target_url, "quantity": order.quantity,
        "total_price": order.total_price, "status": order.status,
        "progress": order.progress, "created_at": str(order.created_at),
        "completed_at": str(order.completed_at) if order.completed_at else None
    }


# ==================== DEVICES ENDPOINTS (Mi Farm) ====================
@app.get("/api/devices")
async def list_devices(user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    if user.role == "admin":
        devices = db.query(Device).all()
    else:
        devices = db.query(Device).filter(Device.owner_id == user.id).all()

    return [{
        "id": d.id, "device_name": d.device_name, "device_model": d.device_model,
        "ip_address": d.ip_address, "status": d.status, "battery": d.battery,
        "last_seen": str(d.last_seen) if d.last_seen else None,
        "current_task": d.current_task, "online": device_manager.is_online(d.id)
    } for d in devices]


@app.post("/api/devices")
async def add_device(req: AddDeviceRequest, user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    device = Device(
        owner_id=user.id,
        device_name=req.device_name,
        device_model=req.device_model
    )
    db.add(device)
    db.commit()
    db.refresh(device)
    return {"id": device.id, "message": "Dispositivo agregado"}


@app.delete("/api/devices/{device_id}")
async def remove_device(device_id: int, user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    device = db.query(Device).filter(Device.id == device_id).first()
    if not device:
        raise HTTPException(404, "Dispositivo no encontrado")
    if user.role != "admin" and device.owner_id != user.id:
        raise HTTPException(403, "No autorizado")
    db.delete(device)
    db.commit()
    return {"message": "Dispositivo eliminado"}


@app.post("/api/devices/{device_id}/task")
async def send_device_task(device_id: int, req: CreateTaskRequest, user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    device = db.query(Device).filter(Device.id == device_id).first()
    if not device:
        raise HTTPException(404, "Dispositivo no encontrado")
    if user.role != "admin" and device.owner_id != user.id:
        raise HTTPException(403, "No autorizado")

    task = DeviceTask(
        device_id=device_id,
        task_type=req.task_type,
        platform=req.platform,
        parameters=req.parameters
    )
    db.add(task)
    db.commit()
    db.refresh(task)

    # Enviar por WebSocket - action = task_type para que el APK lo ejecute
    task_params = json.loads(req.parameters) if req.parameters else {}
    task_params["platform"] = req.platform

    print(f"[API] Sending task to device {device_id}: action={req.task_type}, task_id={task.id}")

    sent = await device_manager.send_task(device_id, {
        "type": "task",
        "action": req.task_type,
        "task_id": task.id,
        "params": task_params
    })

    print(f"[API] Task sent={sent} to device {device_id}")
    return {"task_id": task.id, "sent_to_device": sent}


# ==================== MARKETPLACE ENDPOINTS (BoxPhone) ====================
@app.get("/api/marketplace")
async def list_marketplace(
    platform: Optional[str] = None,
    db: Session = Depends(get_db)
):
    q = db.query(MarketplaceListing).filter(MarketplaceListing.status == MarketplaceStatus.AVAILABLE)
    listings = q.all()
    result = []
    for l in listings:
        owner = db.query(User).filter(User.id == l.owner_id).first()
        device = db.query(Device).filter(Device.id == l.device_id).first()
        result.append({
            "id": l.id, "title": l.title, "description": l.description,
            "owner": owner.username if owner else "N/A",
            "device_model": device.device_model if device else "N/A",
            "device_online": device_manager.is_online(l.device_id) if device else False,
            "price_per_hour": l.price_per_hour, "price_per_day": l.price_per_day,
            "platforms_supported": l.platforms_supported,
            "total_rentals": l.total_rentals, "rating": l.rating,
            "status": l.status
        })
    return result


@app.post("/api/marketplace")
async def create_listing(req: CreateListingRequest, user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    device = db.query(Device).filter(Device.id == req.device_id, Device.owner_id == user.id).first()
    if not device:
        raise HTTPException(404, "Dispositivo no encontrado o no es tuyo")

    listing = MarketplaceListing(
        owner_id=user.id,
        device_id=req.device_id,
        title=req.title,
        description=req.description,
        price_per_hour=req.price_per_hour,
        price_per_day=req.price_per_day,
        platforms_supported=req.platforms_supported
    )
    db.add(listing)
    db.commit()
    db.refresh(listing)
    return {"id": listing.id, "message": "Publicación creada en el marketplace"}


@app.post("/api/marketplace/rent")
async def rent_device(req: RentDeviceRequest, user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    listing = db.query(MarketplaceListing).filter(
        MarketplaceListing.id == req.listing_id,
        MarketplaceListing.status == MarketplaceStatus.AVAILABLE
    ).first()
    if not listing:
        raise HTTPException(404, "Publicación no disponible")
    if listing.owner_id == user.id:
        raise HTTPException(400, "No puedes alquilar tu propio dispositivo")

    total_cost = listing.price_per_hour * req.hours
    if user.balance < total_cost:
        raise HTTPException(400, f"Saldo insuficiente. Necesitas ${total_cost:.2f}")

    # Descontar al comprador
    user.balance -= total_cost
    tx_renter = Transaction(
        user_id=user.id, type="purchase",
        amount=-total_cost, description=f"Alquiler BoxPhone: {listing.title} x{req.hours}h",
        balance_after=user.balance
    )
    db.add(tx_renter)

    # Pagar al dueño (90%, 10% comisión)
    owner = db.query(User).filter(User.id == listing.owner_id).first()
    earning = total_cost * 0.90
    owner.balance += earning
    tx_owner = Transaction(
        user_id=owner.id, type="earning",
        amount=earning, description=f"Ganancia BoxPhone: {listing.title} x{req.hours}h",
        balance_after=owner.balance
    )
    db.add(tx_owner)

    # Crear rental
    rental = MarketplaceRental(
        listing_id=listing.id,
        renter_id=user.id,
        total_cost=total_cost
    )
    db.add(rental)
    listing.status = MarketplaceStatus.RENTED
    listing.total_rentals += 1
    db.commit()

    return {"rental_id": rental.id, "total_cost": total_cost, "balance": user.balance}


@app.get("/api/marketplace/my-listings")
async def my_listings(user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    listings = db.query(MarketplaceListing).filter(MarketplaceListing.owner_id == user.id).all()
    return [{
        "id": l.id, "title": l.title, "device_id": l.device_id,
        "price_per_hour": l.price_per_hour, "price_per_day": l.price_per_day,
        "status": l.status, "total_rentals": l.total_rentals, "rating": l.rating
    } for l in listings]


@app.get("/api/marketplace/my-rentals")
async def my_rentals(user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    rentals = db.query(MarketplaceRental).filter(MarketplaceRental.renter_id == user.id).all()
    result = []
    for r in rentals:
        listing = db.query(MarketplaceListing).filter(MarketplaceListing.id == r.listing_id).first()
        result.append({
            "id": r.id, "listing_title": listing.title if listing else "N/A",
            "total_cost": r.total_cost, "status": r.status,
            "start_time": str(r.start_time), "end_time": str(r.end_time) if r.end_time else None
        })
    return result


# ==================== TRANSACTIONS ====================
@app.get("/api/transactions")
async def list_transactions(user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    if user.role == "admin":
        txs = db.query(Transaction).order_by(desc(Transaction.created_at)).limit(100).all()
    else:
        txs = db.query(Transaction).filter(Transaction.user_id == user.id).order_by(desc(Transaction.created_at)).all()
    return [{
        "id": t.id, "type": t.type, "amount": t.amount,
        "description": t.description, "balance_after": t.balance_after,
        "created_at": str(t.created_at)
    } for t in txs]


# ==================== ADMIN ENDPOINTS ====================
@app.get("/api/admin/stats")
async def admin_stats(admin: User = Depends(get_admin_user), db: Session = Depends(get_db)):
    total_users = db.query(User).count()
    total_orders = db.query(Order).count()
    total_devices = db.query(Device).count()
    total_listings = db.query(MarketplaceListing).count()
    total_revenue = db.query(func.sum(Order.total_price)).scalar() or 0
    pending_orders = db.query(Order).filter(Order.status.in_(["pending", "processing", "in_progress"])).count()
    online_devices = sum(1 for d in db.query(Device).all() if device_manager.is_online(d.id))

    return {
        "total_users": total_users,
        "total_orders": total_orders,
        "total_devices": total_devices,
        "online_devices": online_devices,
        "total_listings": total_listings,
        "total_revenue": round(total_revenue, 2),
        "pending_orders": pending_orders
    }


@app.get("/api/admin/users")
async def admin_list_users(admin: User = Depends(get_admin_user), db: Session = Depends(get_db)):
    users = db.query(User).all()
    return [{
        "id": u.id, "username": u.username, "email": u.email,
        "role": u.role, "balance": u.balance, "is_active": u.is_active,
        "api_key": u.api_key, "created_at": str(u.created_at),
        "last_login": str(u.last_login) if u.last_login else None
    } for u in users]


@app.post("/api/admin/users")
async def admin_create_user(req: AdminCreateUserRequest, admin: User = Depends(get_admin_user), db: Session = Depends(get_db)):
    if db.query(User).filter(User.username == req.username).first():
        raise HTTPException(400, "Username ya existe")
    user = User(
        username=req.username, email=req.email,
        password_hash=hash_password(req.password),
        role=req.role, balance=req.balance,
        api_key=generate_api_key()
    )
    db.add(user)
    db.commit()
    return {"id": user.id, "message": "Usuario creado"}


@app.post("/api/admin/balance")
async def admin_add_balance(req: AddBalanceRequest, admin: User = Depends(get_admin_user), db: Session = Depends(get_db)):
    user = db.query(User).filter(User.id == req.user_id).first()
    if not user:
        raise HTTPException(404, "Usuario no encontrado")
    user.balance += req.amount
    tx = Transaction(
        user_id=user.id, type="deposit", amount=req.amount,
        description=req.description, balance_after=user.balance
    )
    db.add(tx)
    db.commit()
    return {"balance": user.balance, "message": f"Saldo actualizado para {user.username}"}


@app.put("/api/admin/users/{user_id}/toggle")
async def admin_toggle_user(user_id: int, admin: User = Depends(get_admin_user), db: Session = Depends(get_db)):
    user = db.query(User).filter(User.id == user_id).first()
    if not user:
        raise HTTPException(404, "Usuario no encontrado")
    user.is_active = not user.is_active
    db.commit()
    return {"is_active": user.is_active, "message": f"Usuario {'activado' if user.is_active else 'desactivado'}"}


@app.get("/api/admin/orders")
async def admin_all_orders(admin: User = Depends(get_admin_user), db: Session = Depends(get_db)):
    orders = db.query(Order).order_by(desc(Order.created_at)).limit(200).all()
    result = []
    for o in orders:
        service = db.query(Service).filter(Service.id == o.service_id).first()
        user = db.query(User).filter(User.id == o.user_id).first()
        result.append({
            "id": o.id, "user": user.username if user else "N/A",
            "service_name": service.name if service else "N/A",
            "platform": service.platform if service else "N/A",
            "target_url": o.target_url, "quantity": o.quantity,
            "total_price": o.total_price, "status": o.status,
            "progress": o.progress, "created_at": str(o.created_at)
        })
    return result


@app.put("/api/admin/orders/{order_id}/status")
async def admin_update_order_status(order_id: int, status: str = Query(...), admin: User = Depends(get_admin_user), db: Session = Depends(get_db)):
    order = db.query(Order).filter(Order.id == order_id).first()
    if not order:
        raise HTTPException(404, "Pedido no encontrado")
    order.status = status
    if status == "completed":
        order.progress = 100
        order.completed_at = datetime.utcnow()
    db.commit()
    return {"message": "Estado actualizado"}


# ==================== EXTERNAL API (con API Key) ====================
@app.get("/api/v1/services")
async def api_services(api_key: str = Query(...), db: Session = Depends(get_db)):
    user = get_user_by_api_key(api_key, db)
    if not user:
        raise HTTPException(401, "API Key inválida")
    services = db.query(Service).filter(Service.is_active == True).all()
    return [{
        "id": s.id, "name": s.name, "platform": s.platform,
        "category": s.category, "price_per_1000": s.price_per_1000,
        "min": s.min_quantity, "max": s.max_quantity
    } for s in services]


@app.post("/api/v1/order")
async def api_create_order(
    api_key: str = Query(...),
    service_id: int = Query(...),
    target_url: str = Query(...),
    quantity: int = Query(...),
    db: Session = Depends(get_db)
):
    user = get_user_by_api_key(api_key, db)
    if not user:
        raise HTTPException(401, "API Key inválida")

    service = db.query(Service).filter(Service.id == service_id, Service.is_active == True).first()
    if not service:
        raise HTTPException(404, "Servicio no encontrado")

    total_price = (quantity / 1000) * service.price_per_1000
    if user.balance < total_price:
        raise HTTPException(400, "Saldo insuficiente")

    user.balance -= total_price
    order = Order(user_id=user.id, service_id=service_id, target_url=target_url, quantity=quantity, total_price=total_price)
    db.add(order)
    tx = Transaction(user_id=user.id, type="purchase", amount=-total_price, description=f"API Order: {service.name}", balance_after=user.balance)
    db.add(tx)
    db.commit()
    db.refresh(order)
    return {"order_id": order.id, "total": total_price, "balance": user.balance}


@app.get("/api/v1/order/{order_id}")
async def api_order_status(order_id: int, api_key: str = Query(...), db: Session = Depends(get_db)):
    user = get_user_by_api_key(api_key, db)
    if not user:
        raise HTTPException(401, "API Key inválida")
    order = db.query(Order).filter(Order.id == order_id, Order.user_id == user.id).first()
    if not order:
        raise HTTPException(404, "Pedido no encontrado")
    return {"order_id": order.id, "status": order.status, "progress": order.progress}


@app.get("/api/v1/balance")
async def api_balance(api_key: str = Query(...), db: Session = Depends(get_db)):
    user = get_user_by_api_key(api_key, db)
    if not user:
        raise HTTPException(401, "API Key inválida")
    return {"balance": user.balance}


# ==================== WEBSOCKET ENDPOINTS ====================

# Auto-register: APK se conecta solo con API Key, el backend crea el dispositivo si no existe
@app.websocket("/ws/device/{api_key}")
async def ws_device_auto(websocket: WebSocket, api_key: str):
    db = next(get_db())
    user = get_user_by_api_key(api_key, db)
    if not user:
        await websocket.close(code=4001, reason="API Key inválida")
        return

    await websocket.accept()

    # Esperar primer mensaje con info del dispositivo
    try:
        init_data = await asyncio.wait_for(websocket.receive_json(), timeout=10)
    except Exception:
        await websocket.close(code=4002, reason="No se recibió info del dispositivo")
        db.close()
        return

    device_model = init_data.get("model", "Desconocido")
    device_name = init_data.get("name", device_model)
    ip_address = init_data.get("ip", "")
    battery = init_data.get("battery", 0)

    # Buscar dispositivo existente por modelo+owner o crear uno nuevo
    device = db.query(Device).filter(
        Device.owner_id == user.id,
        Device.device_model == device_model
    ).first()

    if not device:
        device = Device(
            owner_id=user.id,
            device_name=device_name,
            device_model=device_model,
            ip_address=ip_address,
            battery=battery
        )
        db.add(device)
        db.commit()
        db.refresh(device)

    device.status = DeviceStatus.ONLINE
    device.last_seen = datetime.utcnow()
    device.ip_address = ip_address
    device.battery = battery
    if device_name and device_name != "Desconocido":
        device.device_name = device_name
    db.commit()

    device_manager.active_connections[device.id] = websocket

    # Confirmar al APK
    await websocket.send_json({
        "type": "registered",
        "device_id": device.id,
        "message": f"Dispositivo registrado como #{device.id}"
    })

    await dashboard_manager.broadcast({
        "type": "device_online", "device_id": device.id,
        "device_name": device.device_name, "owner": user.username,
        "device_model": device_model, "ip_address": ip_address, "battery": battery
    })

    try:
        while True:
            data = await websocket.receive_json()
            msg_type = data.get("type", "")

            if msg_type == "heartbeat":
                device.last_seen = datetime.utcnow()
                device.battery = data.get("battery", 0)
                device.ip_address = data.get("ip", "")
                db.commit()
                await dashboard_manager.broadcast({
                    "type": "device_update", "device_id": device.id,
                    "battery": device.battery, "ip_address": device.ip_address
                })

            elif msg_type == "task_result":
                task_id = data.get("task_id")
                task = db.query(DeviceTask).filter(DeviceTask.id == task_id).first()
                if task:
                    task.status = data.get("status", "completed")
                    task.result = json.dumps(data.get("result", {}))
                    task.completed_at = datetime.utcnow()
                    db.commit()

                await dashboard_manager.broadcast({
                    "type": "task_result", "device_id": device.id,
                    "task_id": task_id, "status": data.get("status"),
                    "result": data.get("result")
                })

            elif msg_type == "log":
                await dashboard_manager.broadcast({
                    "type": "device_log", "device_id": device.id,
                    "device_name": device.device_name,
                    "message": data.get("message", ""),
                    "level": data.get("level", "info")
                })

    except WebSocketDisconnect:
        device_manager.disconnect(device.id)
        device.status = DeviceStatus.OFFLINE
        device.last_seen = datetime.utcnow()
        db.commit()
        await dashboard_manager.broadcast({
            "type": "device_offline", "device_id": device.id,
            "device_name": device.device_name
        })
    finally:
        db.close()


# Mantener endpoint viejo para compatibilidad
@app.websocket("/ws/device/{api_key}/{device_id}")
async def ws_device(websocket: WebSocket, api_key: str, device_id: int):
    db = next(get_db())
    user = get_user_by_api_key(api_key, db)
    if not user:
        await websocket.close(code=4001, reason="API Key inválida")
        return

    device = db.query(Device).filter(Device.id == device_id, Device.owner_id == user.id).first()
    if not device:
        await websocket.close(code=4004, reason="Dispositivo no encontrado")
        return

    await device_manager.connect(device_id, websocket)
    device.status = DeviceStatus.ONLINE
    device.last_seen = datetime.utcnow()
    db.commit()

    await dashboard_manager.broadcast({
        "type": "device_online", "device_id": device_id,
        "device_name": device.device_name, "owner": user.username
    })

    try:
        while True:
            data = await websocket.receive_json()
            msg_type = data.get("type", "")

            if msg_type == "heartbeat":
                device.last_seen = datetime.utcnow()
                device.battery = data.get("battery", 0)
                device.ip_address = data.get("ip", "")
                db.commit()

            elif msg_type == "task_result":
                task_id = data.get("task_id")
                task = db.query(DeviceTask).filter(DeviceTask.id == task_id).first()
                if task:
                    task.status = data.get("status", "completed")
                    task.result = json.dumps(data.get("result", {}))
                    task.completed_at = datetime.utcnow()
                    db.commit()

                await dashboard_manager.broadcast({
                    "type": "task_result", "device_id": device_id,
                    "task_id": task_id, "status": data.get("status"),
                    "result": data.get("result")
                })

            elif msg_type == "log":
                await dashboard_manager.broadcast({
                    "type": "device_log", "device_id": device_id,
                    "device_name": device.device_name,
                    "message": data.get("message", ""),
                    "level": data.get("level", "info")
                })

    except WebSocketDisconnect:
        device_manager.disconnect(device_id)
        device.status = DeviceStatus.OFFLINE
        device.last_seen = datetime.utcnow()
        db.commit()
        await dashboard_manager.broadcast({
            "type": "device_offline", "device_id": device_id,
            "device_name": device.device_name
        })
    finally:
        db.close()


@app.websocket("/ws/dashboard")
async def ws_dashboard(websocket: WebSocket):
    await dashboard_manager.connect(websocket)
    try:
        while True:
            await websocket.receive_text()
    except WebSocketDisconnect:
        dashboard_manager.disconnect(websocket)


@app.websocket("/ws/chat/{token}")
async def ws_chat(websocket: WebSocket, token: str):
    from auth import verify_token
    from jose import jwt as jose_jwt
    from config import SECRET_KEY, ALGORITHM

    # Debug: intentar decodificar manualmente
    try:
        payload_debug = jose_jwt.decode(token, SECRET_KEY, algorithms=[ALGORITHM])
        print(f"[Chat] Token decodificado OK: {payload_debug}")
    except Exception as e:
        print(f"[Chat] Error decodificando token: {e}")

    payload = verify_token(token)
    if not payload:
        print(f"[Chat] Token inválido - verify_token retornó None")
        await websocket.accept()
        await websocket.close(code=4001, reason="Token inválido")
        return

    db = next(get_db())
    try:
        user = db.query(User).filter(User.id == int(payload.get("sub"))).first()
        if not user:
            print(f"[Chat] Usuario no encontrado: {payload.get('sub')}")
            await websocket.accept()
            await websocket.close(code=4001, reason="Usuario no encontrado")
            return

        username = user.username
    finally:
        db.close()

    await chat_manager.connect(websocket, username)
    try:
        while True:
            data = await websocket.receive_text()
            text = data.strip()
            if text and len(text) <= 500:
                await chat_manager.send_message(websocket, text)
    except WebSocketDisconnect:
        await chat_manager.disconnect(websocket)


# ==================== APK AUTO-UPDATE ====================
import os

# ==================== APK MANAGEMENT (PostgreSQL) ====================

@app.get("/api/apk/version")
async def apk_version(db: Session = Depends(get_db)):
    """Devuelve la versión actual de la APK"""
    release = db.query(ApkRelease).order_by(desc(ApkRelease.id)).first()
    if release:
        return {
            "version_code": release.version_code,
            "version_name": release.version_name,
            "download_url": "/api/apk/download",
            "updated_at": release.updated_at.isoformat()
        }
    return {"version_code": 0, "version_name": "0.0.0", "download_url": "/api/apk/download"}

@app.get("/api/apk/download")
async def apk_download(db: Session = Depends(get_db)):
    """Descarga la última APK desde PostgreSQL"""
    release = db.query(ApkRelease).order_by(desc(ApkRelease.id)).first()
    if not release:
        raise HTTPException(status_code=404, detail="No hay APK disponible")
    return StreamingResponse(
        io.BytesIO(release.apk_data),
        media_type="application/vnd.android.package-archive",
        headers={"Content-Disposition": "attachment; filename=PoxAI-Agent.apk"}
    )

@app.post("/api/apk/upload")
async def apk_upload(
    version_code: int = Query(...),
    version_name: str = Query(...),
    file: UploadFile = File(...),
    db: Session = Depends(get_db)
):
    """Sube una nueva APK a PostgreSQL (usado por GitHub Actions)"""
    apk_data = await file.read()

    # Eliminar versiones anteriores para no llenar la DB
    db.query(ApkRelease).delete()
    db.commit()

    # Guardar nueva versión
    release = ApkRelease(
        version_code=version_code,
        version_name=version_name,
        apk_data=apk_data,
        file_size=len(apk_data),
        updated_at=datetime.utcnow()
    )
    db.add(release)
    db.commit()

    print(f"[APK] ✅ APK v{version_name} ({version_code}) guardada en DB - {len(apk_data)} bytes")

    # Notificar a todos los dispositivos conectados que hay actualización
    await dashboard_manager.broadcast({
        "type": "apk_update",
        "version_code": version_code,
        "version_name": version_name
    })

    # Notificar a dispositivos conectados
    for device_id, ws in device_manager.active_connections.items():
        try:
            await ws.send_json({
                "type": "update_available",
                "version_code": version_code,
                "version_name": version_name,
                "download_url": "/api/apk/download"
            })
        except:
            pass

    return {"message": f"APK v{version_name} subida correctamente", "version_code": version_code, "size": len(apk_data)}


# ==================== AUTOMATIONS ENDPOINTS ====================
@app.get("/api/automations")
async def list_automations(user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    if user.role == "admin":
        # Admin ve todas
        autos = db.query(Automation).order_by(desc(Automation.created_at)).all()
    else:
        # Usuario normal solo ve las asignadas a él
        from sqlalchemy import or_
        autos = db.query(Automation).filter(
            or_(Automation.assigned_user_id == user.id, Automation.assigned_user_id == None)
        ).order_by(desc(Automation.created_at)).all()
    return [{
        "id": a.id,
        "name": a.name,
        "action_type": a.action_type,
        "platform": a.platform,
        "target_url": a.target_url,
        "quantity": a.quantity,
        "interval_seconds": a.interval_seconds,
        "device_ids": a.device_ids,
        "comment_text": a.comment_text,
        "status": a.status,
        "progress": a.progress,
        "total_executions": a.total_executions,
        "assigned_user_id": a.assigned_user_id,
        "assigned_username": a.assigned_user.username if a.assigned_user else "Todos",
        "last_executed": a.last_executed.isoformat() if a.last_executed else None,
        "created_at": a.created_at.isoformat() if a.created_at else None
    } for a in autos]


@app.post("/api/automations")
async def create_automation(req: CreateAutomationRequest, user: User = Depends(get_admin_user), db: Session = Depends(get_db)):
    auto = Automation(
        user_id=user.id,
        name=req.name,
        action_type=req.action_type,
        platform=req.platform,
        target_url=req.target_url,
        quantity=req.quantity,
        interval_seconds=req.interval_seconds,
        device_ids=req.device_ids,
        comment_text=req.comment_text,
        total_executions=req.total_executions,
        assigned_user_id=req.assigned_user_id
    )
    db.add(auto)
    db.commit()
    db.refresh(auto)
    return {"id": auto.id, "message": "Automatización creada"}


@app.put("/api/automations/{auto_id}")
async def update_automation(auto_id: int, req: UpdateAutomationRequest, user: User = Depends(get_admin_user), db: Session = Depends(get_db)):
    auto = db.query(Automation).filter(Automation.id == auto_id).first()
    if not auto:
        raise HTTPException(404, "Automatización no encontrada")

    for field in ["name", "action_type", "platform", "target_url", "quantity", "interval_seconds", "device_ids", "comment_text", "total_executions", "assigned_user_id", "status"]:
        val = getattr(req, field, None)
        if val is not None:
            setattr(auto, field, val)

    db.commit()
    return {"message": "Automatización actualizada"}


@app.post("/api/automations/{auto_id}/start")
async def start_automation(auto_id: int, user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    auto = db.query(Automation).filter(Automation.id == auto_id).first()
    if not auto:
        raise HTTPException(404, "Automatización no encontrada")
    auto.status = "running"
    db.commit()
    return {"message": f"Automatización '{auto.name}' iniciada"}


@app.post("/api/automations/{auto_id}/pause")
async def pause_automation(auto_id: int, user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    auto = db.query(Automation).filter(Automation.id == auto_id).first()
    if not auto:
        raise HTTPException(404, "Automatización no encontrada")
    auto.status = "paused"
    db.commit()
    return {"message": f"Automatización '{auto.name}' pausada"}


@app.post("/api/automations/{auto_id}/stop")
async def stop_automation(auto_id: int, user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    auto = db.query(Automation).filter(Automation.id == auto_id).first()
    if not auto:
        raise HTTPException(404, "Automatización no encontrada")
    auto.status = "stopped"
    auto.progress = 0
    db.commit()
    return {"message": f"Automatización '{auto.name}' detenida"}


@app.delete("/api/automations/{auto_id}")
async def delete_automation(auto_id: int, user: User = Depends(get_admin_user), db: Session = Depends(get_db)):
    auto = db.query(Automation).filter(Automation.id == auto_id).first()
    if not auto:
        raise HTTPException(404, "Automatización no encontrada")
    db.delete(auto)
    db.commit()
    return {"message": "Automatización eliminada"}


# ==================== STATIC FILES ====================
_frontend_dir = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "frontend")
app.mount("/", StaticFiles(directory=_frontend_dir, html=True), name="frontend")
