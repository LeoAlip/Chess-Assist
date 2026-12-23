# Chess Assist handoff

- App source: chess-assist-src/
- Build: .github/workflows/build.yml runs prepare.sh (Stockfish 19 ARM64), then gradle assembleDebug
- Menu: Start/Stop, Settings, About
- app/ at repo root: original extension WASM engine, preserved, not built (native Stockfish 19 is used)
- Scope: practice and review only, no live move recommendations
- Untested: Android build and device behaviour of the menu and icon changes
