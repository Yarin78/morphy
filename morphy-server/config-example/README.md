# The server's configuration

Examples of what the public server (`--spring.profiles.active=public`) reads besides the
configuration in its jar. They hold secrets and who may sign in, so the real ones are never in the
repository: Spring Boot reads `config/` in the directory the server runs in, and `/config/` at the
repo's root is ignored by git.

- `application-public.properties` — the Google OAuth client, the token secret, the admins, where
  the web app is
- `allowed-emails.json` — who may sign in, a JSON array of emails; read again when it changes

## Trying the sign-in out locally

```bash
mkdir -p config
cp morphy-server/config-example/application-public.properties morphy-server/config-example/allowed-emails.json config/
mvn package -pl morphy-server -am -DskipTests
java -jar morphy-server/target/morphy-server-0.1-SNAPSHOT.jar --spring.profiles.active=public
cd apps/morphy-web && npm run dev # http://localhost:5173, which proxies to the server on 8080
```

The Google client needs `http://localhost:8080/login/oauth2/code/google` as a redirect URI. After
signing in, Google sends the browser to the server on 8080, which sends it on to the web app
(`app.auth.web-app-url`).
