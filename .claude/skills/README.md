# Voidcraft skills

Reusable how-to guides for anyone working in this repository, human or AI. Claude Code loads them by itself. Every
other agent reads the matching `SKILL.md` before it starts the work.

| Skill | Read it when |
|---|---|
| [copying-a-movie-into-the-game](copying-a-movie-into-the-game/SKILL.md) | an artifact page, demo film or recording is to be copied into Minecraft: its look, camera, motion or sounds |

## Adding one

- One folder a skill, named in lower case with hyphens, with a `SKILL.md` in it. Add a row above.
- It starts with `name` and `description` between two `---` lines. The description says only *when* to read it and
  starts with "Use when".
- Write down what is not obvious from the code: the order of work, the traps, and the file that already does it well.
  A rule everyone must always follow belongs in `AGENTS.md`, and a decision belongs in `docs/decisions/`.
- Keep it short, and check every path and command in it.
- Try it: give a fresh agent the same job without the skill and with it. Keep only what made a difference.
