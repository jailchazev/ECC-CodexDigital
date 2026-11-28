# ECC Mobile connections · v0.2

## GitHub
The app uses GitHub OAuth Device Flow. Register an OAuth App in GitHub Developer settings, enable Device Flow, then enter its **Client ID** in the app's Ajustes. The Client ID is public; do not enter a Client Secret. The user grants `repo read:user` scopes to list private repositories. The access token is stored in encrypted Android preferences. Disconnect removes the locally stored token.

## Backend
Deploy `backend/ecc-api` to Render or another HTTPS host and enter its base URL in Ajustes. Keep provider credentials in backend environment variables only.

## Safety
- Security review is read-only; the app does not apply changes or run shell commands.
- Backend MVP uses an in-memory task list and should not be treated as production multi-user service.
- Review findings are heuristics unless a model API is configured.
- Video engines are displayed as planned integrations; no engine is launched or billed in v0.2.
