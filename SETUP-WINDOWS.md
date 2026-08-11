# Running AI Report Analyzer on Windows — a complete beginner's guide

This guide assumes you have never used Docker, Spring Boot, or a vector database. It explains
what each thing is and why you are installing it, not just what to type.

Set aside about **45 minutes**, most of which is downloads.

---

## Part 0 — What you are about to run, in plain terms

Your app is made of four programs that talk to each other:

| Piece | What it is | Why it exists |
|---|---|---|
| **MySQL** | A regular database | Stores users, document records, chat history |
| **ChromaDB** | A "vector database" | Stores the *meaning* of your document text as numbers, so the app can find relevant paragraphs |
| **Backend** | Java / Spring Boot | The brain. Reads PDFs, calls Google Gemini, answers questions |
| **Frontend** | React in a web page | What you actually look at and click |

Normally you would install all four by hand. That is slow and error-prone. Instead we use
**Docker**, which downloads pre-packaged copies of all four and runs them together with one
command. You install Docker; Docker installs everything else.

**RAG**, the technique this app uses, means: when you ask a question, the app first *searches
your document* for relevant paragraphs, then sends only those paragraphs to the AI along with
your question. That is why answers can cite specific pages instead of being made up.

---

## Part 1 — Install Docker Desktop

Docker needs a Windows feature called **WSL2** turned on first.

### Step 1.1 — Check your Windows version

Press `Windows key + R`, type `winver`, press Enter.

You need **Windows 10 version 2004 or newer**, or **Windows 11**. If you are older than that,
run Windows Update first.

### Step 1.2 — Install WSL2

Click the Start button, type `PowerShell`, **right-click** "Windows PowerShell" and choose
**"Run as administrator"**. A blue window opens. Type:

```powershell
wsl --install
```

Press Enter and wait. When it finishes, **restart your computer**. This is not optional — the
next step fails if you skip the restart.

> If it says WSL is already installed, run `wsl --update` instead, then restart.

### Step 1.3 — Download and install Docker Desktop

1. Go to [Docker Desktop for Windows](https://www.docker.com/products/docker-desktop/)
2. Click **Download for Windows (AMD64)** — unless you have an ARM laptop such as a Surface
   Pro X or Snapdragon device, in which case pick ARM64
3. Run the installer. **Leave "Use WSL 2 instead of Hyper-V" ticked.**
4. Restart when asked
5. Launch **Docker Desktop** from the Start menu
6. Accept the terms. You can skip the sign-in — an account is not required
7. **Wait** until the whale icon in your system tray stops animating and Docker Desktop says
   **"Engine running"** in the bottom-left corner

> **Docker Desktop must be running every time you want to start the app.** This is the single
> most common beginner mistake. If you see `error during connect` or
> `docker daemon is not running`, the answer is always: open Docker Desktop and wait for
> "Engine running".

### Step 1.4 — Confirm it works

Open PowerShell (a normal one, admin not needed) and run:

```powershell
docker --version
docker compose version
```

Both should print a version number. If `docker` is "not recognized", close and reopen
PowerShell — the installer changed your PATH and only new windows see it.

---

## Part 2 — Get a free Gemini API key

The app cannot summarize anything without this. It is free.

1. Go to [Google AI Studio](https://aistudio.google.com/apikey)
2. Sign in with a Google account
3. Click **Create API key**
4. Copy the key. It looks like `AIzaSy...` and is about 39 characters

**Treat this like a password.** Do not paste it into a chat, a screenshot, or GitHub. If you
ever leak one, delete it in AI Studio and make a new one.

---

## Part 3 — Get the project onto your computer

Unzip the project somewhere simple with **no spaces in the path**. A good choice:

```
C:\projects\ai-report-analyzer
```

Avoid `Desktop`, `Documents`, or `OneDrive`. OneDrive in particular syncs files while Docker
is reading them and causes strange, hard-to-diagnose failures.

Open the folder. You should see `docker-compose.yml`, `README.md`, `backend`, and `frontend`.
If instead you see a single folder that contains those, go one level deeper — **the folder
containing `docker-compose.yml` is your working folder.**

---

## Part 4 — Create your settings file

The project ships `.env.example`, a template. You copy it to `.env` and fill in two secrets.

### Step 4.1 — Open PowerShell in the right folder

In File Explorer, in your project folder, click the address bar, type `powershell`, press
Enter. PowerShell opens already pointed at that folder.

Confirm you are in the right place:

```powershell
dir docker-compose.yml
```

If it says "cannot find path", you are in the wrong folder.

### Step 4.2 — Copy the template

```powershell
Copy-Item .env.example .env
```

### Step 4.3 — Generate a JWT secret

`JWT_SECRET` is the key the app uses to sign login tokens. It must be long and random. Do not
invent one by hand — humans pick predictably. Run:

```powershell
$bytes = New-Object byte[] 48
[Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
[Convert]::ToBase64String($bytes)
```

Copy the line of gibberish it prints.

### Step 4.4 — Fill in the file

```powershell
notepad .env
```

Find these two lines and paste your values after the `=`, with **no spaces around the `=`**
and **no quotes**:

```
GEMINI_API_KEY=AIzaSy...your key here...
JWT_SECRET=...the base64 gibberish from step 4.3...
```

Correct:
```
GEMINI_API_KEY=AIzaSyABC123
```
Wrong — these will fail:
```
GEMINI_API_KEY = AIzaSyABC123      <- spaces around =
GEMINI_API_KEY="AIzaSyABC123"      <- quotes
```

Save with `Ctrl+S` and close Notepad. Leave every other setting alone.

---

## Part 5 — Start it

Make sure **Docker Desktop is running**, then in PowerShell:

```powershell
docker compose up --build
```

**The first run takes 10–20 minutes.** It is downloading Java, Node, MySQL, and ChromaDB and
compiling the app. Later runs take under a minute. A slow first run is normal, not a hang.

You will see a torrent of coloured log text. That is expected. Watch for:

```
ara-backend  | Started ReportAnalyzerApplication in 12.456 seconds
```

That line means it worked. **Leave this window open** — closing it stops the app.

### Step 5.1 — Open the app

In your browser go to:

```
http://localhost:3000
```

Click **Create one** to register an account. Use any email; it is stored locally and no mail
is sent. **Password must be at least 12 characters** — shorter ones are rejected by the
server with a validation error.

Then upload a PDF, open it from the document list, and click **Generate summary**.

> Start with a small, text-based PDF — 5 to 20 pages. A **scanned** PDF (a photo of paper)
> will fail with "No extractable text found", because there is no text in the file to read,
> only an image. That is the app working correctly, not a bug.

### Step 5.2 — Stopping and restarting

Stop it: click the PowerShell window and press `Ctrl+C`, then:

```powershell
docker compose down
```

Start it again later (fast, no rebuild):

```powershell
docker compose up
```

Your account and documents survive restarts. To wipe everything and start clean:

```powershell
docker compose down -v
```

The `-v` deletes the stored data. Without it, data is kept.

---

## Part 6 — When something goes wrong

Work through these in order.

### "docker: error during connect" / "the docker daemon is not running"
Docker Desktop is not started. Open it, wait for **"Engine running"**, try again.

### "port is already allocated"
Another program is using a port this app needs (3000, 8080, 3306, or 8000). Either quit that
program, or change the port in `.env` — for example `FRONTEND_PORT=3001`.

**If you change `FRONTEND_PORT`, you must also change `CORS_ALLOWED_ORIGINS` in `.env`** to
include the new address, like `http://localhost:3001`. If you do not, logging in fails with a
403 error. This tripped up the project itself — see the note in `docker-compose.yml`.

### "GEMINI_API_KEY is required"
Your `.env` is missing, in the wrong folder, or the line has quotes/spaces. Re-read Part 4.
Confirm the file is named exactly `.env` — Notepad sometimes saves `.env.txt`. Check with:

```powershell
dir .env
```

### The page loads but login fails with 403
Almost always the `FRONTEND_PORT` / `CORS_ALLOWED_ORIGINS` mismatch above.

### The page is blank or says it cannot connect
The backend is probably still starting. Give it 60 seconds. Check its health:

```powershell
curl http://localhost:8080/actuator/health
```

Healthy looks like `{"status":"UP"}`.

### Summarising fails with a 400 or 429 from Google
- `400` — your API key is wrong or was revoked. Make a new one.
- `429` — you hit the free tier rate limit. Wait a minute and retry.

### Something else
Show yourself the logs. This is the single most useful debugging skill:

```powershell
docker compose logs backend --tail 100
```

Swap `backend` for `frontend`, `mysql`, or `chroma` as needed. Copy the error text and search
for it, or paste it back to me.

---

## Part 7 — Honest status

Read this before you conclude the app is broken.

Verified by actually running it:
- The backend's 20 automated tests pass
- The frontend compiles and its screens render correctly
- The nginx config is syntactically valid and serves the right security headers

**Never executed anywhere, including by me:**
- The Docker stack as a whole. I had no Docker available, so `docker compose up` has never
  been run against this project by anyone yet. You will be the first.
- The actual document pipeline — PDF extraction, embedding, retrieval, summarisation, chat.
  Every test so far used a fake AI. **No real Gemini call has ever been made.**
- MySQL and ChromaDB. Tests used an in-memory stand-in database.

So expect the first run to surface problems. That is normal for the first execution of any
system, and it is not a reason to assume you did something wrong. Copy the error and we work
through it.

Four real bugs were already found and fixed by reviewing these config files before you
downloaded anything:

1. A YAML syntax error in `docker-compose.yml` that would have stopped the stack instantly
2. A CORS/Origin mismatch that would have made every login fail with 403
3. An nginx rule that silently stripped the Content-Security-Policy from the main page
4. A ChromaDB version pin (`0.6.3`) incompatible with this version of Spring AI, which is
   v2-API-only

Bug 4 is the one most likely to still bite, because unlike the others I could not test the fix
end to end. If the backend logs mention Chroma, collections, tenants, `404`, or `410`, that is
where to look.
