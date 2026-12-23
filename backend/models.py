from sqlalchemy import create_engine, Column, Integer, String, Float, Boolean, DateTime, Text, ForeignKey, Enum as SQLEnum, LargeBinary
from sqlalchemy.ext.declarative import declarative_base
from sqlalchemy.orm import sessionmaker, relationship
from datetime import datetime
import enum
from config import DATABASE_URL

engine = create_engine(DATABASE_URL, connect_args={"check_same_thread": False} if "sqlite" in DATABASE_URL else {})
SessionLocal = sessionmaker(autocommit=False, autoflush=False, bind=engine)
Base = declarative_base()


class UserRole(str, enum.Enum):
    USER = "user"
    ADMIN = "admin"


class OrderStatus(str, enum.Enum):
    PENDING = "pending"
    PROCESSING = "processing"
    IN_PROGRESS = "in_progress"
    COMPLETED = "completed"
    CANCELLED = "cancelled"
    FAILED = "failed"


class DeviceStatus(str, enum.Enum):
    ONLINE = "online"
    OFFLINE = "offline"
    BUSY = "busy"
    ERROR = "error"


class MarketplaceStatus(str, enum.Enum):
    AVAILABLE = "available"
    RENTED = "rented"
    UNAVAILABLE = "unavailable"


class ServiceCategory(str, enum.Enum):
    FOLLOWERS = "followers"
    LIKES = "likes"
    VIEWS = "views"
    COMMENTS = "comments"
    SHARES = "shares"
    LIVE_VIEWS = "live_views"


class Platform(str, enum.Enum):
    INSTAGRAM = "instagram"
    FACEBOOK = "facebook"
    TIKTOK = "tiktok"
    YOUTUBE = "youtube"
    TWITTER = "twitter"
    TELEGRAM = "telegram"


# ==================== USERS ====================
class User(Base):
    __tablename__ = "users"
    id = Column(Integer, primary_key=True, index=True)
    username = Column(String(50), unique=True, index=True, nullable=False)
    email = Column(String(100), unique=True, index=True, nullable=False)
    password_hash = Column(String(255), nullable=False)
    role = Column(String(20), default=UserRole.USER)
    balance = Column(Float, default=0.0)
    api_key = Column(String(100), unique=True, nullable=True)
    is_active = Column(Boolean, default=True)
    created_at = Column(DateTime, default=datetime.utcnow)
    last_login = Column(DateTime, nullable=True)

    # Relationships
    orders = relationship("Order", back_populates="user")
    devices = relationship("Device", back_populates="owner")
    marketplace_listings = relationship("MarketplaceListing", back_populates="owner")
    marketplace_rentals = relationship("MarketplaceRental", back_populates="renter")
    transactions = relationship("Transaction", back_populates="user")


# ==================== SERVICES (SMM) ====================
class Service(Base):
    __tablename__ = "services"
    id = Column(Integer, primary_key=True, index=True)
    name = Column(String(100), nullable=False)
    platform = Column(String(20), nullable=False)
    category = Column(String(30), nullable=False)
    description = Column(Text, nullable=True)
    price_per_1000 = Column(Float, nullable=False)
    min_quantity = Column(Integer, default=100)
    max_quantity = Column(Integer, default=100000)
    is_active = Column(Boolean, default=True)
    avg_time_minutes = Column(Integer, default=60)
    created_at = Column(DateTime, default=datetime.utcnow)

    orders = relationship("Order", back_populates="service")


# ==================== ORDERS ====================
class Order(Base):
    __tablename__ = "orders"
    id = Column(Integer, primary_key=True, index=True)
    user_id = Column(Integer, ForeignKey("users.id"), nullable=False)
    service_id = Column(Integer, ForeignKey("services.id"), nullable=False)
    target_url = Column(String(500), nullable=False)
    quantity = Column(Integer, nullable=False)
    total_price = Column(Float, nullable=False)
    status = Column(String(20), default=OrderStatus.PENDING)
    progress = Column(Integer, default=0)  # porcentaje 0-100
    created_at = Column(DateTime, default=datetime.utcnow)
    completed_at = Column(DateTime, nullable=True)

    user = relationship("User", back_populates="orders")
    service = relationship("Service", back_populates="orders")


# ==================== DEVICES (Mi Farm) ====================
class Device(Base):
    __tablename__ = "devices"
    id = Column(Integer, primary_key=True, index=True)
    owner_id = Column(Integer, ForeignKey("users.id"), nullable=False)
    device_name = Column(String(100), nullable=False)
    device_model = Column(String(50), nullable=True)
    ip_address = Column(String(45), nullable=True)
    status = Column(String(20), default=DeviceStatus.OFFLINE)
    battery = Column(Integer, default=0)
    last_seen = Column(DateTime, nullable=True)
    android_version = Column(String(20), nullable=True)
    app_version = Column(String(20), nullable=True)
    current_task = Column(String(200), nullable=True)
    created_at = Column(DateTime, default=datetime.utcnow)

    owner = relationship("User", back_populates="devices")
    tasks = relationship("DeviceTask", back_populates="device")


class DeviceTask(Base):
    __tablename__ = "device_tasks"
    id = Column(Integer, primary_key=True, index=True)
    device_id = Column(Integer, ForeignKey("devices.id"), nullable=False)
    order_id = Column(Integer, ForeignKey("orders.id"), nullable=True)
    task_type = Column(String(50), nullable=False)
    platform = Column(String(20), nullable=False)
    parameters = Column(Text, nullable=True)  # JSON
    status = Column(String(20), default="pending")
    result = Column(Text, nullable=True)
    created_at = Column(DateTime, default=datetime.utcnow)
    completed_at = Column(DateTime, nullable=True)

    device = relationship("Device", back_populates="tasks")


# ==================== MARKETPLACE (BoxPhone) ====================
class MarketplaceListing(Base):
    __tablename__ = "marketplace_listings"
    id = Column(Integer, primary_key=True, index=True)
    owner_id = Column(Integer, ForeignKey("users.id"), nullable=False)
    device_id = Column(Integer, ForeignKey("devices.id"), nullable=False)
    title = Column(String(200), nullable=False)
    description = Column(Text, nullable=True)
    price_per_hour = Column(Float, nullable=False)
    price_per_day = Column(Float, nullable=False)
    platforms_supported = Column(String(200), nullable=True)  # comma separated
    status = Column(String(20), default=MarketplaceStatus.AVAILABLE)
    total_rentals = Column(Integer, default=0)
    rating = Column(Float, default=0.0)
    created_at = Column(DateTime, default=datetime.utcnow)

    owner = relationship("User", back_populates="marketplace_listings")
    device = relationship("Device")
    rentals = relationship("MarketplaceRental", back_populates="listing")


class MarketplaceRental(Base):
    __tablename__ = "marketplace_rentals"
    id = Column(Integer, primary_key=True, index=True)
    listing_id = Column(Integer, ForeignKey("marketplace_listings.id"), nullable=False)
    renter_id = Column(Integer, ForeignKey("users.id"), nullable=False)
    start_time = Column(DateTime, default=datetime.utcnow)
    end_time = Column(DateTime, nullable=True)
    total_cost = Column(Float, default=0.0)
    status = Column(String(20), default="active")
    created_at = Column(DateTime, default=datetime.utcnow)

    listing = relationship("MarketplaceListing", back_populates="rentals")
    renter = relationship("User", back_populates="marketplace_rentals")


# ==================== TRANSACTIONS ====================
class Transaction(Base):
    __tablename__ = "transactions"
    id = Column(Integer, primary_key=True, index=True)
    user_id = Column(Integer, ForeignKey("users.id"), nullable=False)
    type = Column(String(20), nullable=False)  # deposit, purchase, earning, withdrawal
    amount = Column(Float, nullable=False)
    description = Column(String(300), nullable=True)
    balance_after = Column(Float, nullable=False)
    created_at = Column(DateTime, default=datetime.utcnow)

    user = relationship("User", back_populates="transactions")


# ==================== ACTIVITY LOG ====================
class ActivityLog(Base):
    __tablename__ = "activity_logs"
    id = Column(Integer, primary_key=True, index=True)
    user_id = Column(Integer, nullable=True)
    action = Column(String(100), nullable=False)
    details = Column(Text, nullable=True)
    ip_address = Column(String(45), nullable=True)
    created_at = Column(DateTime, default=datetime.utcnow)


# ==================== AUTOMATIONS ====================
class Automation(Base):
    __tablename__ = "automations"
    id = Column(Integer, primary_key=True, index=True)
    user_id = Column(Integer, ForeignKey("users.id"), nullable=False)
    name = Column(String(100), nullable=False)
    action_type = Column(String(50), nullable=False)  # social_like, social_follow, social_comment, social_share, social_view
    platform = Column(String(20), nullable=False)  # instagram, tiktok, facebook, youtube, twitter
    target_url = Column(String(500), nullable=True)
    quantity = Column(Integer, default=1)  # cantidad por ejecución
    interval_seconds = Column(Integer, default=60)  # intervalo entre ejecuciones
    device_ids = Column(String(500), default="all")  # "all" o "1,2,3"
    comment_text = Column(Text, nullable=True)  # texto para comentarios
    status = Column(String(20), default="stopped")  # stopped, running, paused
    progress = Column(Integer, default=0)  # ejecuciones completadas
    total_executions = Column(Integer, default=0)  # total objetivo (0 = infinito)
    assigned_user_id = Column(Integer, ForeignKey("users.id"), nullable=True)  # null = todos, o ID del usuario asignado
    last_executed = Column(DateTime, nullable=True)
    created_at = Column(DateTime, default=datetime.utcnow)

    user = relationship("User", foreign_keys=[user_id])
    assigned_user = relationship("User", foreign_keys=[assigned_user_id])


# ==================== APK RELEASES ====================
class ApkRelease(Base):
    __tablename__ = "apk_releases"
    id = Column(Integer, primary_key=True, index=True)
    version_code = Column(Integer, nullable=False)
    version_name = Column(String(20), nullable=False)
    apk_data = Column(LargeBinary, nullable=False)
    file_size = Column(Integer, default=0)
    updated_at = Column(DateTime, default=datetime.utcnow)


def init_db():
    Base.metadata.create_all(bind=engine)


def get_db():
    db = SessionLocal()
    try:
        yield db
    finally:
        db.close()
