# ECC CodexDigital API · MVP 0.2

FastAPI service for the Android companion app.

## Deploy on Render
Create a Web Service from this repository and set:
- Root directory: repository root
- Runtime: Docker
- Dockerfile: `backend/ecc-api/Dockerfile`
- Health check: `/health`

Or use the included Render Blueprint. Set environment variables in Render, never in Android or Git:
- `ECC_ALLOWED_ORIGINS`: comma-separated exact origins for any web client (native Android doesn't require browser CORS)
- `ECC_APP_API_KEY`: required shared app access key for protected API endpoints; set it in Render and enter the same value in the app Ajustes (stored encrypted locally)
- `ECC_MODEL_API_KEY`: optional provider key, server-only
- `ECC_MODEL_BASE_URL`, `ECC_MODEL_NAME`: optional OpenAI-compatible model endpoint/model

Endpoints:
- `GET /health`
- `POST /api/v1/tasks/plan` with `{"prompt":"..."}`
- `GET /api/v1/tasks`
- `GET /api/v1/tasks/{id}`
- `POST /api/v1/reviews/security` with `{"diff":"..."}`
- `GET /api/v1/video/engines`

## Important MVP boundaries
- Protected endpoints require `X-ECC-API-Key`; `/health` is public. Use a long random key and rotate it if exposed. This is a personal MVP access gate, not full user identity/authentication; add per-user auth and rate limits before public multi-user launch.
- If no model key is configured, planning is a deterministic rules-based fallback, not an AI inference. The response explicitly reports `model_enabled: false`.
- Security review is heuristic unless a model is configured. It is advisory and never applies code.
- Task storage is in-memory and resets on redeploy. Add managed PostgreSQL, user authentication, rate limiting, quotas and audit logging before multi-user/production use.
- Video engines are only registered as planned adapters. Deploy each engine separately; do not run GPU video models on the Android device.
- GitHub OAuth Device Flow is implemented in Android. Register an OAuth App, enable Device Flow, and enter its public Client ID under Ajustes. Authorization scope `repo read:user` grants access to private repositories, so approve only if comfortable with that access. Token is stored using AndroidX encrypted preferences and is never sent to ECC backend.
- Release APKs are debug builds. Do not use for production distribution.

Run locally:
```bash
cd backend/ecc-api
pip install -r requirements.txt
uvicorn app.main:app --reload
pytest
```
