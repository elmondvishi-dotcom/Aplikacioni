# Distributed Task Battle System

A distributed Java 17 application made of four independent services that run on
2–3 laptops on the same LAN. A **Task Service** creates small puzzles, players
solve them in a **Solver Service**, a **Score Service** (Java RMI) checks the answers
and keeps the scoreboard, and a **Coordinator/Gateway** connects them all over TCP sockets.

Plain Java only: no frameworks and no external libraries (it has its own small JSON helper).

---

## 1. Project structure

```
distributed-task-battle/
├── config.properties          shared settings (IPs, ports, player name ...)
├── build.bat / build.sh       compile everything into battle.jar
├── run-coordinator.bat        start scripts (pass extra key=value arguments)
├── run-task.bat
├── run-solver.bat             console Solver
├── run-solver-gui.bat         graphical Solver (Swing)
├── run-score.bat
├── docs/solver-gui.png        screenshot of the GUI
└── src/
    ├── common/                shared code (copied to every laptop inside battle.jar)
    │   ├── Json.java              minimal JSON parser/serializer
    │   ├── Message.java           protocol message {type, from, to, payload}
    │   ├── MessageType.java       REGISTER, TASK, ANSWER, RESULT, HEARTBEAT, ERROR, SCOREBOARD
    │   ├── Connection.java        socket wrapper: one JSON message per line, thread-safe send
    │   ├── CoordinatorClient.java client link: register, heartbeat reply, auto-reconnect
    │   ├── Config.java            config.properties + command-line overrides
    │   ├── Log.java               [TIME] [SERVICE] message
    │   ├── NetUtil.java           finds the laptop's real LAN IP (for RMI)
    │   ├── Task.java, TaskType.java
    │   ├── ScoreService.java      RMI remote interface
    │   ├── SubmitResult.java      serializable result of submitAnswer
    │   ├── Scoreboards.java       scoreboard payload and console formatting
    │   └── ServiceNames.java      routing names / constants
    ├── coordinator/
    │   ├── CoordinatorMain.java   entry point + console (list, quit)
    │   ├── CoordinatorServer.java ServerSocket, thread pool, routing, heartbeat
    │   ├── ClientHandler.java     one thread per connected service
    │   ├── ServiceRegistry.java   ConcurrentHashMap of online services
    │   └── ServiceInfo.java
    ├── task/
    │   ├── TaskServiceMain.java   auto-generation + console (new, random, burst, ...)
    │   ├── TaskFactory.java       random tasks + correct answers
    │   └── ExpressionEvaluator.java  integer arithmetic parser
    ├── solver/
    │   ├── SolverCore.java        task queue, worker threads, time limits, network (shared logic)
    │   ├── SolverListener.java    events from the core to a user interface
    │   ├── SolverMain.java        console interface
    │   ├── SolverGui.java         graphical interface (Swing)
    │   ├── TaskCard.java          one task in the GUI (countdown, answer field, YES/NO)
    │   ├── Ui.java                dark theme + custom-painted Swing components
    │   ├── ActiveTask.java
    │   └── ScoreClient.java       RMI client (scoreboard)
    └── score/
        ├── ScoreServiceMain.java  RMI registry + socket link to the Coordinator
        ├── ScoreServiceImpl.java  RMI implementation, ConcurrentHashMap, scoreboard.txt
        └── AnswerValidator.java   lenient answer comparison
```

---

## 2. Architecture

```mermaid
flowchart LR
    subgraph L1["Laptop 1"]
        C["Coordinator / Gateway<br/>TCP :5000<br/>registry + routing + heartbeat"]
        T["Task Service"]
    end
    subgraph L2["Laptop 2"]
        S["Solver Service<br/>(player)"]
    end
    subgraph L3["Laptop 3"]
        SC["Score Service<br/>RMI registry :1099<br/>remote object :1100<br/>scoreboard.txt"]
    end

    T -- "TASK (question) / TASK (answer key)" --> C
    C -- "TASK" --> S
    C -- "TASK + correctAnswer" --> SC
    S -- "ANSWER" --> C
    C -- "ANSWER" --> SC
    SC -- "RESULT" --> C
    C -- "RESULT" --> S
    C -- "RESULT (copy)" --> T
    C -. "HEARTBEAT 5 s" .-> T
    C -. "HEARTBEAT 5 s" .-> S
    C -. "HEARTBEAT 5 s" .-> SC
    S == "RMI: getScoreboard() / getPlayerScore()" ==> SC
```

ASCII version:

```
        LAPTOP 1                                   LAPTOP 2
 +----------------------+                    +------------------+
 |    Task Service      |                    |  Solver Service  |
 +----------+-----------+                    +--+------------+--+
            | TCP (JSON lines)                  |  TCP       |
            v                                   v            |
 +----------------------------------------------------+      |
 |       Coordinator / Gateway   (port 5000)          |      |  RMI
 |  registry | router | heartbeat 5 s | thread pool   |      |  getScoreboard()
 +-------------------------+--------------------------+      |  getPlayerScore()
                           | TCP (JSON lines)                 |
                           v                                  v
                +------------------------------------------------+
                |  Score Service   RMI :1099 (+ object :1100)    |  LAPTOP 3
                |  ConcurrentHashMap scores -> scoreboard.txt    |
                +------------------------------------------------+
```

### Message flow of one task

```
TaskService --TASK{taskId, taskType, content, points, timeLimitSeconds, correctAnswer}--> Coordinator --> ScoreService
TaskService --TASK{taskId, taskType, content, points, timeLimitSeconds}----------------> Coordinator --> every SolverService
Solver      --ANSWER{taskId, player, answer|"TIMEOUT"}--------------------------------> Coordinator --> ScoreService
ScoreService--RESULT{taskId, player, status, pointsAwarded, totalScore, correctAnswer}-> Coordinator --> Solver (+ copy to TaskService)
```

### Protocol

Each socket message is **one line of JSON** ending with `\n`:

```json
{"type":"TASK","from":"TaskService","to":"SolverService","payload":{"taskId":"TB85M-3","taskType":"SORT_NUMBERS","content":"16 38 66 71 8 72","points":20,"timeLimitSeconds":45}}
```

| Type | Direction | Meaning |
|---|---|---|
| REGISTER | service → Coordinator (and the Coordinator's reply) | `{name, role, ip, port, ...}`; reply `{status:"OK", services:[...]}` |
| TASK | Task → Solver(s) / Task → Score | the question, or the answer key with `correctAnswer` |
| ANSWER | Solver → Score | `{taskId, player, answer, timedOut, elapsedMs}` |
| RESULT | Score → Solver and Task | `{status: CORRECT/WRONG/TIMEOUT/TOO_LATE/..., pointsAwarded, totalScore, correctAnswer, winner}` |
| HEARTBEAT | Coordinator ⇄ service | sent every 5 s; the service replies |
| ERROR | Coordinator/any → sender | `{reason, originalType, originalTo, taskId}` |
| SCOREBOARD | request (no payload) / response `{scores:[{player,score}]}` | scoreboard over sockets |

**Routing:** `to` may be an exact service name (`Solver-alice`) or a role
(`SolverService`). A role delivers the message to every service with that role,
so with two players both get every task: that is the "battle".

**Scoring - the first correct answer wins:** only the first player who answers a task
correctly gets its points (`CORRECT`). A correct answer that arrives later gets 0 points and
the status `TOO_LATE`, with the winner's name in `winner`. Wrong answers (`WRONG`) and
timeouts (`TIMEOUT`) give 0 points, and each player can answer a task only once
(`ALREADY_ANSWERED`). The winner is chosen with an atomic `ConcurrentHashMap.putIfAbsent()`,
so even answers that arrive at the same moment produce exactly one winner.

---

## 3. Build

Java 17 or newer (JDK) is required on the build laptop; the other laptops only need a Java 17+ runtime.

```bat
build.bat          (Windows)
./build.sh         (Linux / macOS)
```

This creates `battle.jar`. **Copy `battle.jar`, `config.properties` and the `run-*.bat` files to every laptop**
(a USB stick or a shared folder is fine).

Manual build, without the scripts:

```bat
javac --release 17 -d out -sourcepath src src\coordinator\CoordinatorMain.java src\task\TaskServiceMain.java src\solver\SolverMain.java src\score\ScoreServiceMain.java
jar cf battle.jar -C out .
```

---

## 4. Running on separate laptops

Example deployment:

| Laptop | Runs | Example IP |
|---|---|---|
| Laptop 1 | Coordinator + Task Service | 192.168.1.10 |
| Laptop 2 | Solver Service (player) | 192.168.1.11 |
| Laptop 3 | Score Service | 192.168.1.12 |

### Step 0: all laptops on the same network
* Connect all laptops to the **same Wi-Fi/router**. University and guest Wi-Fi often block traffic
  between devices ("client isolation"); if nothing connects, use a phone hotspot or a home router.
* On each laptop run `ipconfig` and write down the **IPv4 address of the Wi-Fi adapter**
  (ignore "vEthernet", "VirtualBox", "VMware" adapters).
* Test it: from Laptop 2, `ping 192.168.1.10` must answer (Windows blocks ping by default; see the firewall section).

### Step 1: edit `config.properties` (the same file on every laptop)
```properties
coordinator.host=192.168.1.10   # Laptop 1
coordinator.port=5000
score.host=192.168.1.12         # Laptop 3
score.rmiPort=1099
score.objectPort=1100
```

### Step 2: Laptop 1, start the Coordinator (first)
```bat
run-coordinator.bat
```
It prints the laptop's IP addresses. Type `list` at any time to see the registry.

### Step 3: Laptop 3, start the Score Service
```bat
run-score.bat rmi.hostname=192.168.1.12
```
`rmi.hostname` sets `java.rmi.server.hostname`. If you leave it out, the service detects the IP of the
adapter that leads to the Coordinator and prints it. Check that it shows the Wi-Fi IP, **not 127.0.0.1**.

### Step 4: Laptop 1, start the Task Service (second terminal)
```bat
run-task.bat
```
Commands: `new` (create a task step by step), `random [TYPE]`, `burst 3`, `auto on|off`, `list`, `board`, `quit`.

### Step 5: Laptop 2, start a Solver
```bat
run-solver.bat player=alice
```
Type an answer and press Enter. With several open tasks use `#3 answer`.
Commands: `/list`, `/board` (RMI), `/me` (RMI), `/status`, `/quit`.
A second player can run another Solver on any laptop with `player=bob`.

**Or the graphical Solver** (same network logic, built with Swing, which is part of Java, so nothing to install):
```bat
run-solver-gui.bat player=alice
```

![Solver GUI](docs/solver-gui.png)

* each open task is a card with a colored type badge, points, a countdown bar (green, then orange, then red)
  and a blinking red border in the last 5 seconds
* text answers: type and press Enter (or Submit). Yes/no tasks (prime, palindrome): **YES / NO** buttons
* a green/red/orange banner shows CORRECT / WRONG / TIME'S UP, and the score counts up
* the leaderboard is loaded over **RMI** (`getScoreboard`, `getPlayerScore`), and your row is highlighted
* the activity log shows the same timestamped log lines as the console (the console window stays open too)
* if the player name is not in the config, a dialog asks for it

> Any setting can be given on the command line, which overrides `config.properties`:
> `java -cp battle.jar solver.SolverMain coordinator.host=192.168.1.10 player=bob`
>
> To test everything on **one** laptop, use `coordinator.host=127.0.0.1` and `score.host=127.0.0.1`.

### Start order and restarts
The order is only a recommendation. Clients retry the Coordinator every 3 s, so you can start them in any
order, and if the Coordinator restarts they reconnect on their own. The scoreboard is reloaded from `scoreboard.txt`.

---

## 5. Windows firewall notes

Windows blocks incoming connections by default. Open the ports on the laptops that **receive** connections.
Run **Command Prompt as Administrator**:

**Laptop 1 (Coordinator):**
```bat
netsh advfirewall firewall add rule name="TaskBattle Coordinator 5000" dir=in action=allow protocol=TCP localport=5000
```

**Laptop 3 (Score Service, RMI):**
```bat
netsh advfirewall firewall add rule name="TaskBattle RMI 1099" dir=in action=allow protocol=TCP localport=1099
netsh advfirewall firewall add rule name="TaskBattle RMI 1100" dir=in action=allow protocol=TCP localport=1100
```
RMI uses **two** ports: the registry (1099) and the remote object itself. The project fixes the object
port to 1100 (`score.objectPort`); otherwise RMI would choose a random port and the firewall would block it.

**Optional: allow ping (all laptops):**
```bat
netsh advfirewall firewall add rule name="Allow ping" protocol=icmpv4:8,any dir=in action=allow
```

More tips:
* When Java starts for the first time, Windows may show "Allow access?". Tick **Private networks** and click Allow.
* The Wi-Fi network profile should be **Private** (Settings → Network & Internet → Wi-Fi → your network → Private).
  On a "Public" network, many rules do not apply.
* Antivirus suites (Avast, Kaspersky, ...) have their own firewall; allow `java.exe` there too.
* Check that a port is reachable from another laptop with PowerShell: `Test-NetConnection 192.168.1.10 -Port 5000`.
* Remove the rules after the presentation: `netsh advfirewall firewall delete rule name="TaskBattle Coordinator 5000"`.

### Troubleshooting

| Symptom | Cause / fix |
|---|---|
| `Coordinator not reachable ... Connection refused` | Coordinator not started, or wrong port |
| `Connection attempt ... timed out` | wrong IP, firewall, or Wi-Fi client isolation |
| `/board` → `RMI call failed: Connection refused to host: 127.0.0.1` | Score Service started without the right `rmi.hostname`; restart it with `rmi.hostname=<its Wi-Fi IP>` |
| `/board` → RMI timeout | ports 1099/1100 blocked on Laptop 3 |
| `ERROR ... Target service 'ScoreService' is not available` | Score Service not running or not connected to the Coordinator |

---

## 6. Explanation for the project report

### How socket communication works
The Coordinator opens a `ServerSocket` on port 5000 and listens on all network interfaces. Each other
service creates a `java.net.Socket` to the Coordinator's IP address, which it reads from `config.properties`
or the command line; no address is hardcoded. The services never connect to each other directly: the
Coordinator is a **gateway**, and all traffic goes through it in a star topology.

The connection is a TCP stream, so the project defines its own **framing**: each message is one JSON object
on one line (`{"type":...,"from":...,"to":...,"payload":{...}}\n`). The receiver reads with
`BufferedReader.readLine()` and parses the JSON; the sender writes the line and flushes. Line breaks inside
strings are escaped, so one line is always one complete message. The first message on a connection must be
`REGISTER`; the Coordinator then stores the service (name, role, IP, port, socket) in its registry. For every
later message it reads the `to` field, looks the target up in the registry, overwrites `from` with the
sender's registered name (so a service cannot impersonate another one) and writes the message to the
target's socket. If the target does not exist, or the message is not valid JSON or has an unknown type, the
Coordinator answers with an `ERROR` message.

To detect clients that disappear without closing the socket (Wi-Fi lost, laptop sleeping), the Coordinator
sends `HEARTBEAT` every 5 seconds and each service replies. A service that stays silent for 15 seconds is
removed from the registry and its socket is closed. Clients use a read timeout in the same way: after 20
seconds without any message from the Coordinator, they reconnect. Every `IOException` is caught and logged,
the service is unregistered, and the program keeps running.

The Score Service also offers **Java RMI**. It creates an RMI registry on port 1099 and binds a
`ScoreServiceImpl` object (exported on fixed port 1100) under the name `ScoreService`. A Solver calls
`getScoreboard()` or `getPlayerScore()` as if it were a local method; RMI turns the call into network
messages and the result (a `Map` / `SubmitResult`) is serialized back. `java.rmi.server.hostname` is set to
the laptop's real LAN IP, because the stub sent to clients contains this address.

### How multithreading is used
* **Coordinator:** one "accept" thread waits for new connections. Each accepted socket is handed to a
  `ClientHandler` running on a **fixed thread pool** (`ExecutorService`), so each client has its own thread and a slow
  or dead client never blocks the others. A `ScheduledExecutorService` runs the heartbeat every 5 s. The
  registry is a `ConcurrentHashMap`, and `Connection.send()` is `synchronized` so that the heartbeat thread
  and routing threads never mix their bytes on the same socket.
* **Solver:** the network thread only puts received tasks into a `LinkedBlockingQueue` (the task queue). A
  pool of worker threads (5 by default) takes tasks from the queue, so several tasks can be open at the same
  time. Each worker waits for its answer with `CompletableFuture.get(timeLimit)`. The main thread reads the
  console and completes the right future. If the time runs out, a `TimeoutException` makes the worker send
  `TIMEOUT`. An atomic `remove()` on a `ConcurrentSkipListMap` decides whether the answer or the timeout wins.
* **Solver GUI:** Swing allows changes to components only on its Event Dispatch Thread. The network and worker
  threads therefore pass events to the GUI with `SwingUtilities.invokeLater()`, and blocking RMI calls run on a
  separate background thread, so the window never freezes. A Swing `Timer` updates the countdowns 4 times per second.
* **Task Service:** a scheduled thread generates tasks automatically while the main thread handles the console.
* **Score Service:** RMI runs each remote call on its own thread, and ANSWER messages arrive on the socket
  thread at the same time. The scores are kept in a `ConcurrentHashMap` (`merge()` for atomic addition), and the
  file is written in a `synchronized` method, through a temporary file and an atomic replace.

### Why this is a microservices architecture
* Each service is a **separate program** with its own `main`, its own process and its own responsibility
  (create tasks, solve tasks, score answers, route messages), and each can run on a different machine.
* Services are **loosely coupled**. They only share a message contract (JSON protocol plus the RMI
  interface), not memory or a database. They address each other by **logical name/role** through the
  Coordinator, which works as an API gateway and service registry (service discovery).
* They can be **deployed, restarted and scaled independently**. Several Solvers can join at runtime, and if
  the Score Service restarts, the others keep running and its data comes back from `scoreboard.txt`.
* **Failures are isolated.** When one service crashes or disconnects, the Coordinator removes it (heartbeat)
  and answers with ERROR messages instead of crashing, and clients reconnect automatically.
* Each service **owns its data**: only the Score Service knows the correct answers and the scores.

---

## 7. Test scenarios for screenshots

Take each screenshot with the relevant consoles side by side.

| # | Scenario | How to reproduce | What should be visible |
|---|---|---|---|
| 1 | **Registration** | Start Coordinator, Score, Task, Solver | Coordinator: `REGISTER ...` lines and the registry table with the IPs of the different laptops |
| 2 | **Correct answer** | Task: `new` → `6` → `(12 + 7) * 3` → Enter → Enter. Solver: type `57` | Solver: `RESULT ...: CORRECT! +15 points`; Score: `CORRECT task ...` + `Scoreboard saved`; Coordinator: `ROUTE TASK / ANSWER / RESULT` |
| 3 | **Wrong answer** | Task: `random IS_PRIME`; Solver: type the wrong yes/no | Solver: `WRONG. You said ..., correct answer ...`; Score: `WRONG ... expected ...` |
| 4 | **Timeout** | Task: `new` → `1` → `hello` → Enter → `10` (10 s limit). Do not answer | Solver: `TIME IS UP for task #n - sending TIMEOUT` then `RESULT ...: TIMEOUT`; Score: `TIMEOUT task ...` |
| 5 | **Multiple tasks at the same time** | Task: `burst 3`; Solver: `/list`, then `#2 answer`, then a plain answer | Three task boxes, `/list` with three open tasks and their remaining seconds, answers handled independently |
| 6 | **Disconnected client** | Close the Solver window (or turn off Laptop 2's Wi-Fi) | Coordinator: `Connection lost with Solver-alice` / `HEARTBEAT missed ... silent for 15 s` → `UNREGISTERED ...`; nothing crashes |
| 7 | **Missing target service → ERROR** | Stop the Score Service, then Task: `random` | Coordinator: `Cannot route TASK ... target 'ScoreService' is not online`; Task: `ERROR from Coordinator: Target service 'ScoreService' is not available` |
| 8 | **Coordinator restart / reconnect** | Close the Coordinator, wait, start it again | Clients: `Connection to the Coordinator lost` → `Reconnecting in 3 s` → `REGISTERED` again |
| 9 | **RMI scoreboard across laptops** | Solver: `/board` and `/me` | Solver: scoreboard table; Score: `RMI getScoreboard() called (RMI client 192.168.1.11)` (the IP proves it is remote) |
| 10 | **Persistence** | Open `scoreboard.txt` on Laptop 3; restart the Score Service | File content; `Loaded N player(s) from scoreboard.txt` |
| 11 | **Two players battle** (optional) | Second Solver with `player=bob` | Both receive the same task; scoreboard shows both players |
| 11b | **GUI** | `run-solver-gui.bat player=alice`, Task: `burst 3` | Several task cards with countdowns; after answering, the green CORRECT banner and the leaderboard with your row highlighted |
| 12 | **Invalid message** (optional) | From another laptop: `telnet 192.168.1.10 5000` (enable the Windows feature "Telnet Client" first), type `hello` + Enter | Telnet shows `{"type":"ERROR",...,"reason":"Invalid message: ..."}`; Coordinator logs `Invalid message from ...` |

Tip: set `coordinator.logHeartbeats=true` for one run to capture heartbeat lines in a screenshot.
