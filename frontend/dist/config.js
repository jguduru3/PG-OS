// Development default. In production the container entrypoint overwrites this file
// from the API_URL environment variable (empty = same origin as the web app).
window.__PGC_CONFIG__ = { apiUrl: 'http://localhost:8080' };
