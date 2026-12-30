# Chat memory: one record for every agent

**Status: Partially Done.** This is the working design for #95. When it is built, its contracts move to [Assistant and MCP](assistant-and-mcp.md) and this page goes.

## What went wrong

A coding agent keeps a session of its own, and iCode treated that session as the chat's memory. So the memory was gone whenever the session was:

| What the user does | What happened in 1.4.0 |
|---|---|
| Duplicates a chat | The copy shows everything; the agent starts empty |
| Switches to another agent in a chat | The new agent starts empty |
| Comes back to the first agent | It knows nothing of what was said meanwhile |
| Goes on after the agent lost its session | OpenCode, LarpCode and Codex stop with an error, each time. Claude Code, DeepSeek Harness and Antigravity start empty and say nothing |
| Works in a very long chat | The oldest messages are deleted, and a shared chat is cut at its end |

## The rule

**iCode's chat is the only true record. An agent's session is a working copy that may be lost at any time.**

Four things follow:

1. **The chat is whole.** Every message is kept. The newest are in the chat's own file, as before; older ones move to a second file that is only added to, so a save costs the same however long the chat is.
2. **There is one export**, whole, for the user (Share) and for an agent (the handover).
3. **The chat says who answered each message**, down to the agent's session. So iCode knows what each agent has seen, and before a message it sends what is missing, and nothing twice.
4. **An agent says whether its session still exists**, before each turn. A lost one is replaced, and the user is told.

## The handover

What an agent has not seen comes with the user's next message:

- the newest part word for word, up to a fixed size, and what was before it as its summary, where the chat has one;
- the path of the whole export, in the runtime, for everything else.

The agent gets it as a record of what was said, not as orders. It opens the file only when it needs more. The file is written anew at each handover and goes when the chat is deleted. It lies in the runtime because an agent cannot see iCode's own storage, and it needs no iCode tool, since these can be off for an agent.

## What was weighed

| Way | Why not |
|---|---|
| A new session after an error, nothing else | It no longer stops, but it still forgets |
| The agent's own copy function | Helps with a copy alone, and with the same agent alone |
| Writing the chat into each agent's own session format | Six formats that change with every update |
| The whole chat in the message | Too large for many models, and paid for each time |
| A summary alone | Loses the details |
| A memory tool | Works only if the model asks, and iCode's tools can be off for an agent |

## What it does not promise

- What is sent has no thoughts of another model. The file has those the chat shows.
- A model can fail to open the file. The part word for word is there for that.
- The first message after a handover costs its size in tokens.
- In a chat from before this, the first message to its agent brings the record once, though the agent may know it.
- A new chat starts empty. That is what New is for.

## Steps

| Step | What | Status |
|---|---|---|
| 1 | Whole chats, whole export | Done |
| 2 | Handover for all six agents, with one test each of them must pass | Done in code and tests; to be tried with a real agent on a phone |
| 3 | Backup and Restore: one file with the saved chats, their files and the rules, never a key or a sign-in | Not Started; an HTML design comes first |
