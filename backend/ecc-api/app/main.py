from __future__ import annotations

import os
import re
import uuid
import hmac
from datetime import datetime, timezone
from typing import Literal

import httpx
from fastapi import FastAPI, Header, HTTPException, Depends
from fastapi.middleware.cors import CORSMiddleware
from pydantic import BaseModel, Field

app = FastAPI(title="ECC CodexDigital API", version="0.3.0")
# Configure exact Android/web origins for production; "*" is intentionally not used.
allowed_origins = [x.strip() for x in os.getenv("ECC_ALLOWED_ORIGINS", "").split(",") if x.strip()]
app.add_middleware(
    CORSMiddleware,
    allow_origins=allowed_origins,
    allow_credentials=False,
    allow_methods=["GET", "POST"],
    allow_headers=["Authorization", "Content-Type", "X-ECC-API-Key"],
)

TASKS: dict[str, dict] = {}  # MVP only; replace with PostgreSQL persistence before multi-user production.


class PlanRequest(BaseModel):
    prompt: str = Field(min_length=4, max_length=12000)


class ReviewRequest(BaseModel):
    diff: str = Field(min_length=3, max_length=40000)


class TaskResponse(BaseModel):
    id: str
    kind: Literal["plan", "analysis"]
    status: Literal["completed"]
    result: dict
    created_at: str


def require_app_key(x_ecc_api_key: str | None = Header(default=None)) -> None:
    expected = os.getenv("ECC_APP_API_KEY", "")
    if not expected:
        raise HTTPException(status_code=503, detail="ECC_APP_API_KEY no está configurada en el servidor.")
    if not x_ecc_api_key or not hmac.compare_digest(x_ecc_api_key, expected):
        raise HTTPException(status_code=401, detail="Clave de acceso ECC inválida.")


def now() -> str:
    return datetime.now(timezone.utc).isoformat()


async def model_response(prompt: str) -> str | None:
    """Optional OpenAI-compatible model call; API key remains server-side."""
    api_key = os.getenv("ECC_MODEL_API_KEY")
    endpoint = os.getenv("ECC_MODEL_BASE_URL", "https://api.openai.com/v1").rstrip("/")
    model = os.getenv("ECC_MODEL_NAME", "gpt-4.1-mini")
    if not api_key:
        return None
    try:
        async with httpx.AsyncClient(timeout=45) as client:
            response = await client.post(
                f"{endpoint}/chat/completions",
                headers={"Authorization": f"Bearer {api_key}"},
                json={"model": model, "messages": [
                    {"role": "system", "content": "You are ECC CodexDigital's software planning assistant. Be concise, identify assumptions, security risks, and testable steps. Do not claim to execute changes."},
                    {"role": "user", "content": prompt},
                ]},
            )
            response.raise_for_status()
            return response.json()["choices"][0]["message"]["content"]
    except (httpx.HTTPError, KeyError, IndexError, TypeError):
        raise HTTPException(status_code=502, detail="El proveedor de IA no respondió correctamente.")


@app.get("/health")
def health():
    return {"status": "ok", "service": "ecc-codexdigital-api", "version": app.version}


@app.post("/api/v1/tasks/plan", response_model=TaskResponse, dependencies=[Depends(require_app_key)])
async def create_plan(request: PlanRequest):
    answer = await model_response(
        "Planifica esta tarea de desarrollo. Devuelve objetivo, supuestos, pasos ordenados, pruebas, riesgos y criterio de aceptación:\n"
        + request.prompt
    )
    if answer is None:
        # Honest, deterministic starter behavior while no model provider is configured.
        answer = (
            "Modo de reglas (sin modelo conectado).\n"
            f"Objetivo recibido: {request.prompt}\n"
            "1. Aclarar requisitos y restricciones.\n"
            "2. Inspeccionar el código y dependencias afectadas.\n"
            "3. Proponer un cambio mínimo y reversible.\n"
            "4. Añadir pruebas y revisión de seguridad.\n"
            "5. Ejecutar CI y validar antes de publicar.\n"
            "Configura ECC_MODEL_API_KEY en el backend para análisis generativo."
        )
    item = {"id": str(uuid.uuid4()), "kind": "plan", "status": "completed",
            "result": {"text": answer, "model_enabled": bool(os.getenv("ECC_MODEL_API_KEY"))},
            "created_at": now()}
    TASKS[item["id"]] = item
    return item


@app.get("/api/v1/tasks", dependencies=[Depends(require_app_key)])
def list_tasks():
    return {"items": list(TASKS.values())[-50:]}


@app.get("/api/v1/tasks/{task_id}", dependencies=[Depends(require_app_key)])
def get_task(task_id: str):
    if task_id not in TASKS:
        raise HTTPException(status_code=404, detail="Tarea no encontrada")
    return TASKS[task_id]


@app.post("/api/v1/reviews/security", dependencies=[Depends(require_app_key)])
async def review_security(request: ReviewRequest):
    diff = request.diff
    findings: list[dict] = []
    patterns = [
        (r"(?i)(api[_-]?key|secret|password|token)\s*[:=]\s*['\"][^'\"]{8,}", "Posible credencial incrustada", "high"),
        (r"(?i)-----BEGIN (RSA|OPENSSH|EC) PRIVATE KEY-----", "Clave privada detectada", "critical"),
        (r"(?i)android:usesCleartextTraffic\s*=\s*['\"]true", "Tráfico HTTP sin cifrar habilitado", "high"),
        (r"(?i)disable.*(auth|security)|permitAll\s*\(", "Posible debilitamiento de controles", "medium"),
    ]
    for pattern, title, severity in patterns:
        if re.search(pattern, diff):
            findings.append({"severity": severity, "title": title, "recommendation": "Verifica el cambio; usa secretos de entorno y controles seguros."})
    model_text = await model_response(
        "Realiza revisión de seguridad estática y de impacto del siguiente diff. No lo apliques. "
        "Enumera riesgos, evidencia y recomendaciones; no inventes contexto.\n\n" + diff
    )
    if model_text:
        findings.append({"severity": "info", "title": "Análisis asistido por modelo", "details": model_text})
    return {
        "review_id": str(uuid.uuid4()),
        "status": "review_only",
        "applied": False,
        "summary": "Revisión heurística" + (" y modelo" if model_text else " (sin modelo conectado)"),
        "findings": findings,
        "model_enabled": bool(os.getenv("ECC_MODEL_API_KEY")),
        "notice": "Este endpoint nunca aplica ni modifica archivos.",
    }


@app.get("/api/v1/video/engines", dependencies=[Depends(require_app_key)])
def video_engines():
    return {"engines": [
        {"id": "moneyprinterturbo", "name": "MoneyPrinterTurbo", "configured": bool(os.getenv("MPT_SERVICE_URL")), "status": "planned"},
        {"id": "hyperframes", "name": "HyperFrames", "configured": bool(os.getenv("HYPERFRAMES_SERVICE_URL")), "status": "planned"},
        {"id": "openmontage", "name": "OpenMontage", "configured": bool(os.getenv("OPENMONTAGE_SERVICE_URL")), "status": "planned"},
    ], "message": "Adapters and job queue will be added after each engine is deployed and reviewed."}
