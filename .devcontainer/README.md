# Testing with GitHub Codespaces (free, no card)

A codespace runs the backend (API, database and Redis) in the cloud, so both apps can
connect to it from your phones.

**Good for test sessions, not for real riders.** A codespace switches off after a period
of inactivity (30 minutes by default) and free use is limited each month. While it's off,
the apps can't connect. For launch, use a server that's always on (see `deploy/oracle`).

## First time (about 5 minutes)

1. On GitHub, open the **Riding-App** repository → green **Code** button → **Codespaces**
   tab → **Create codespace on main**. The first start takes a few minutes.
2. When the editor opens, find the **Terminal** at the bottom (or menu ☰ → Terminal → New
   Terminal) and run:

   ```bash
   bash .devcontainer/start.sh
   ```

3. Answer the two questions:
   - your mobile number (becomes the admin)
   - the numbers allowed to sign in without SMS, e.g. `71234567,72345678`. Use one number
     for the rider app and another for the driver app.
4. It prints:

   ```
    Server address for the apps:  https://xxxx-3000.app.github.dev
    Test numbers sign in with code:  482913
   ```

5. If it also says *Make it reachable*: open the **PORTS** tab next to the terminal,
   right-click port **3000** → **Port Visibility** → **Public**.
6. On each phone: open the app → tap **Server** at the bottom of the sign-in screen →
   enter the address → **Save**. Sign in with a test number and the code.

## Next times

Open the same codespace from **github.com/codespaces** (don't create a new one: a new one
starts with an empty database and a new address). The API starts by itself; the address
and code show in the terminal, or run `bash .devcontainer/start.sh` again to see them.

## Useful

| Task | How |
|---|---|
| Stay on longer | github.com/settings/codespaces → **Default idle timeout** → up to 240 minutes |
| See the server log (and SMS codes for numbers not on the test list) | `tail -f /tmp/ride-api.log` |
| Change test numbers | edit `backend/.env`, then `bash .devcontainer/start.sh` |
| Approve a driver (until the admin page exists) | `cd backend && npm run approve-driver -- 72345678; cd ..` |
| Make someone admin / remove admin | `cd backend && npm run create-admin -- 71234567; cd ..` / `... create-admin -- --remove 71234567` |
| Get the latest code | `git pull`, then `cd backend && npm run build && cd .. && bash .devcontainer/start.sh` |
| Check free hours used | github.com/settings/billing |

Stop the codespace when you're done testing (github.com/codespaces → ⋯ → Stop) to save
free hours. It also stops by itself after the idle timeout.
