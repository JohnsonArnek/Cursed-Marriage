# Contributing

Bug reports and focused pull requests are welcome.

## Development requirements

- Java 25
- Minecraft 26.2
- Node.js 22 or newer for the optional Worker

Run the complete local verification before opening a pull request:

```powershell
./gradlew.bat clean build
cd backend
npm ci
npm run check
```

Do not commit Minecraft access tokens, Worker session tokens, Cloudflare API
tokens, `.dev.vars`, or local instance configuration. Changes to authentication,
privacy, or destructive data operations should include tests and a concise
security rationale in the pull request.
