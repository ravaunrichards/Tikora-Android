# Security Policy

- Never commit credentials, signing keys, private certificates, access tokens, or production secrets.
- Treat Android as an untrusted public client.
- Never embed Supabase service-role credentials or LiveKit/payment provider secrets.
- Enforce authorization and row-level access on trusted backend services.
- Validate payment transactions server-side.
- Request Android runtime permissions only when a relevant user action requires them.
- Keep dependencies patched and review security advisories before release.
- Report vulnerabilities privately to the repository owner.
