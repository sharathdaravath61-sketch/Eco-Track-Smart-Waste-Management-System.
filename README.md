# Eco-Track - Smart Waste Management Monitoring System
Pure Java 17+ (no Maven, no libraries). Backend: `com.sun.net.httpserver`; frontend: HTML/CSS/JS in `public/`.

## Run
    ./run.sh          (Linux/Mac)      run.bat   (Windows)
Open http://localhost:8080   (custom port: `./run.sh 9000`)

## How it maps to the presentation
- IoT sensors: each bin reports a fill level every 3 s (simulated in Store.tick). You can also post a reading by hand: POST /api/bins/{id}/sensor level=85
- Cloud analytics: Store.analytics(), alerts, "time to full" prediction
- Optimised routes: only bins >= 70% are visited, ordered nearest-neighbour from the depot; compared with a traditional visit-every-bin route
- Impact: km, fuel and CO2 saved. Dashboard, fleet and bin management screens.

## Structure
    src/com/ecotrack/App.java, Store.java, Models.java, Json.java
    public/index.html, style.css, app.js
Data is in memory and resets on restart.
