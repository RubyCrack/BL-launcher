# System Prompt and HMI Separation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Rewrite the BL-LAUNCHER engineering prompt and automotive HMI skill as two current, concise and non-overlapping instruction sources.

**Architecture:** `BL-LAUNCHER_SYSTEM_PROMPT.md` owns stable engineering context and cross-cutting constraints. `.agents/skills/automotive-hmi-design/SKILL.md` owns visual design and in-car UX, with its existing reference files retained as the detailed visual system. The two documents share only the project/hardware context and driving-safety priority.

**Tech Stack:** Markdown system instructions, Codex skill metadata, Android 9/API 28, AC8257/Jancar project documentation.

## Global Constraints

- The system prompt must not contain detailed color, typography, spacing, dashboard-composition, XML-layout or Canvas-design rules.
- The HMI skill must not contain telemetry, Binder/CAN, storage, general architecture, non-visual profile management or project-wide test policy.
- Android 9/API 28 and AC8257/Jancar remain the tested target; other OEM integrations remain unverified.
- CAN/Binder access remains read-only and diagnostic unless the user explicitly authorizes a researched write operation.
- Current class names and contracts must be verified from code rather than frozen into a long inventory.
- Rules use three strengths: mandatory, avoid by default, and permitted with justification.
- Performance claims require evidence proportional to their risk.

---

### Task 1: Rewrite the general engineering prompt

**Files:**
- Modify: `BL-LAUNCHER_SYSTEM_PROMPT.md`

**Interfaces:**
- Consumes: `docs/superpowers/specs/2026-08-12-system-prompt-hmi-separation-design.md`, current Gradle configuration and tracked project documentation.
- Produces: the stable project-wide engineering instructions used for non-visual BL-LAUNCHER work.

- [ ] **Step 1: Replace the current 453-line prompt with the approved nine-section structure**

Write sections for role/scope, stable product context, priorities, work protocol, functional integrations, Android engineering/performance, compatibility/privacy, validation/delivery, and specialised documentation.

- [ ] **Step 2: Preserve current engineering boundaries**

Include Android 9/API 28 compatibility, AC8257/Jancar limitations, incremental changes, profile-aware preferences, media/map/telemetry/diagnostic areas, passive CAN/Binder policy, lifecycle cleanup, hot-path allocation control, storage/privacy and proportional verification.

- [ ] **Step 3: Remove volatile inventories and visual duplication**

Replace class-by-class state claims with instructions to inspect current code. Refer visual UI work to `.agents/skills/automotive-hmi-design/SKILL.md` without copying its thresholds, themes or component rules.

- [ ] **Step 4: Validate prompt scope and terminology**

Run: `rg -n '48dp|64dp|14sp|Montserrat|Light theme|ConstraintLayout|onDraw|Classic, Card|color|typograph|spacing' BL-LAUNCHER_SYSTEM_PROMPT.md`

Expected: no detailed HMI rules; any match is only a short link or scope boundary.

Run: `rg -n 'Android 9|API 28|AC8257|Jancar|CAN|Binder|testDebugUnitTest|assembleDebug' BL-LAUNCHER_SYSTEM_PROMPT.md`

Expected: stable engineering and validation boundaries are present.

- [ ] **Step 5: Commit the prompt rewrite**

```bash
git add BL-LAUNCHER_SYSTEM_PROMPT.md
git commit -m "docs: modernize BL-LAUNCHER system prompt"
```

### Task 2: Refocus the automotive HMI skill

**Files:**
- Modify: `.agents/skills/automotive-hmi-design/SKILL.md`
- Preserve: `.agents/skills/automotive-hmi-design/references/color-system.md`
- Preserve: `.agents/skills/automotive-hmi-design/references/typography.md`
- Preserve: `.agents/skills/automotive-hmi-design/references/spacing-touch.md`
- Preserve: `.agents/skills/automotive-hmi-design/references/components.md`

**Interfaces:**
- Consumes: the system prompt boundary created in Task 1 and the existing visual reference files.
- Produces: a visual-design-only skill with clear activation, reference routing and verification.

- [ ] **Step 1: Rewrite activation and scope**

Trigger on visual UI, dashboards, Settings presentation, themes, typography, spacing, touch interaction, XML layouts and custom-view appearance. Explicitly route non-visual engineering questions back to `BL-LAUNCHER_SYSTEM_PROMPT.md`.

- [ ] **Step 2: Keep current product visual context**

Retain Classic/Card/Performance, theme families, music progress variants, optional album backdrop, common Settings language and profile-specific visual preferences. Tell implementers to verify current resource and component names before editing.

- [ ] **Step 3: Separate visual constraints from general engineering**

Keep glance readability, touch safety, contrast, hierarchy, density, animation restraint and graphic cost. Remove project-wide lifecycle, telemetry, storage, architecture and generic build policy. Keep build/inspection steps only as visual-change verification.

- [ ] **Step 4: Validate skill metadata and references**

Run: `rg -n 'telemetry|Binder|CAN|SharedPreferences|repository|architecture' .agents/skills/automotive-hmi-design/SKILL.md`

Expected: no general-engineering rules; a match is permitted only in the explicit out-of-scope statement.

Run: `test -f .agents/skills/automotive-hmi-design/references/color-system.md && test -f .agents/skills/automotive-hmi-design/references/typography.md && test -f .agents/skills/automotive-hmi-design/references/spacing-touch.md && test -f .agents/skills/automotive-hmi-design/references/components.md`

Expected: exit status 0.

- [ ] **Step 5: Commit the HMI skill rewrite**

```bash
git add .agents/skills/automotive-hmi-design/SKILL.md
git commit -m "docs: focus automotive HMI skill on visual design"
```

### Task 3: Verify the instruction boundary as a pair

**Files:**
- Verify: `BL-LAUNCHER_SYSTEM_PROMPT.md`
- Verify: `.agents/skills/automotive-hmi-design/SKILL.md`

**Interfaces:**
- Consumes: the two rewritten instruction documents.
- Produces: evidence that their responsibilities are complete, current and non-overlapping.

- [ ] **Step 1: Check formatting and placeholders**

Run: `git diff --check && rg -n 'TODO|TBD|INSERTA|resto del código|omitted for brevity' BL-LAUNCHER_SYSTEM_PROMPT.md .agents/skills/automotive-hmi-design/SKILL.md`

Expected: no whitespace errors and no unfinished markers.

- [ ] **Step 2: Check size and explicit cross-routing**

Run: `wc -l BL-LAUNCHER_SYSTEM_PROMPT.md .agents/skills/automotive-hmi-design/SKILL.md && rg -n 'automotive-hmi-design|BL-LAUNCHER_SYSTEM_PROMPT' BL-LAUNCHER_SYSTEM_PROMPT.md .agents/skills/automotive-hmi-design/SKILL.md`

Expected: both files are materially shorter than their combined original 598 lines and each names the other only for scope routing.

- [ ] **Step 3: Review the final two-file diff**

Run: `git diff HEAD~2..HEAD -- BL-LAUNCHER_SYSTEM_PROMPT.md .agents/skills/automotive-hmi-design/SKILL.md`

Expected: all useful stable rules are owned by one document, with no substantial duplicated instruction block.

- [ ] **Step 4: Commit only if validation requires a correction**

```bash
git add BL-LAUNCHER_SYSTEM_PROMPT.md .agents/skills/automotive-hmi-design/SKILL.md
git commit -m "docs: align BL-LAUNCHER instruction boundaries"
```
