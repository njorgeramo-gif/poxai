import os

# App
APP_NAME = "PoxAI"
APP_VERSION = "1.0.0"

# Security
SECRET_KEY = os.getenv("SECRET_KEY", "poxai-secret-key-change-in-production-2024")
ALGORITHM = "HS256"
ACCESS_TOKEN_EXPIRE_MINUTES = 60 * 24  # 24 horas

# Database
PORT = int(os.getenv("PORT", "8000"))
DATABASE_URL = os.getenv("DATABASE_URL", "sqlite:///./poxai.db")

# Admin
ADMIN_USER = os.getenv("ADMIN_USER", "admin")
ADMIN_PASS = os.getenv("ADMIN_PASS", "admin123")
ADMIN_EMAIL = os.getenv("ADMIN_EMAIL", "admin@poxai.com")

# API Key prefix
API_KEY_PREFIX = "pox_"
