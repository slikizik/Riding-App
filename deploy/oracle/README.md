# Running the backend on Oracle Cloud (free)

About 30–45 minutes the first time. You need: an Oracle Cloud account, your PC, and
`riding-app.bundle` (the code).

## 1. Create the account

1. Go to **cloud.oracle.com** and choose **Start for free**.
2. **Home region:** pick **South Africa Central (Johannesburg)**, the closest to Gaborone.
   It can't be changed later.
3. Oracle asks for a bank card to check your identity. Always Free services aren't charged.

## 2. Create the server

1. Menu (☰) → **Compute** → **Instances** → **Create instance**.
2. **Name:** `ride-server`.
3. **Image:** click *Change image* → **Canonical Ubuntu** → **24.04**.
4. **Shape:** click *Change shape* → **Ampere** → `VM.Standard.A1.Flex`, 2 OCPUs and 12 GB memory
   (shows "Always Free-eligible"). If Oracle says it's out of capacity, use **AMD**
   `VM.Standard.E2.1.Micro` instead (smaller, also free; the setup adds swap for it).
5. **Networking:** keep "Create new virtual cloud network" and "Assign a public IPv4 address".
6. **SSH keys:** choose **Generate a key pair for me** and click **Save private key**.
   Keep this file safe: it's the only way into the server.
7. Click **Create**. When it shows *Running*, copy the **Public IP address**.

## 3. Open the web ports

The server must accept web traffic (ports 80 and 443):

1. On the instance page, click the **Subnet** link (under Primary VNIC).
2. Open **Security** (or **Security Lists**) → **Default Security List**.
3. **Add Ingress Rules**: Source CIDR `0.0.0.0/0`, IP Protocol **TCP**,
   Destination Port Range `80,443`. Save.

## 4. Copy the code and connect

On your Windows PC, open **PowerShell** in the folder with the key and `riding-app.bundle`.
Replace `KEY` with the key file's name and `IP` with the server's public IP:

```powershell
scp -i KEY riding-app.bundle ubuntu@IP:
ssh -i KEY ubuntu@IP
```

Type `yes` if asked about the fingerprint. If Windows says the key file permissions are too
open, run this once and try again:

```powershell
icacls KEY /inheritance:r /grant:r "$($env:USERNAME):(R)"
```

## 5. Install

You're now on the server (the prompt shows `ubuntu@ride-server`). Run:

```bash
git clone riding-app.bundle ride-platform
sudo bash ride-platform/deploy/oracle/setup.sh
```

It asks two things:

- **Your mobile number:** becomes the admin account.
- **Test numbers:** phones that may sign in without SMS while you test, e.g.
  `71234567,72345678`. Include yours and any testers'.

After 5–10 minutes it prints:

```
 Server address for the app:  https://1-2-3-4.sslip.io
 Test numbers sign in with code:  482913
```

## 6. Use it in the app

Open the rider app → tap **Server** at the bottom of the sign-in screen → enter the address →
**Save**. Sign in with a test number and the code.

## Later

| Task | How |
|---|---|
| Install a new version | Copy the new `riding-app.bundle` up (step 4), then on the server: `cd ride-platform && git pull ../riding-app.bundle main && sudo bash deploy/oracle/setup.sh` |
| Change settings (test numbers, SMS provider…) | `sudo nano /etc/ride/backend.env`, then `sudo systemctl restart ride-api` |
| See the server log | `journalctl -u ride-api -f` |
| Back up the database | `sudo -u postgres pg_dump ride > backup-$(date +%F).sql` |

Notes:
- **Admin website:** your server address followed by `/admin`.
- **Road routes:** add `ROUTING_PROVIDER=osrm` and `OSRM_URL=https://router.project-osrm.org` to
  `/etc/ride/backend.env` for testing. Before launch, run your own OSRM (free software) with the
  Botswana map instead; the public server is for light use only.
- **Push notifications:** see `docs/push-notifications.md`.
- The address uses **sslip.io**, a free service that turns the IP into a web address with a real
  HTTPS certificate. With your own domain, point it at the IP and run the setup with
  `sudo DOMAIN=api.yourdomain.co.bw bash deploy/oracle/setup.sh`.
- Oracle may reclaim Always Free servers it considers idle for a long time. Upgrading the
  account to "Pay As You Go" stops that, and Always Free resources stay free.
