
"""Axon AI — FastAPI backend. Model identity hidden from clients."""
import os
import json
from typing import AsyncGenerator

from fastapi import FastAPI, Depends, Request
from fastapi.responses import StreamingResponse, JSONResponse
from openai import AsyncOpenAI
from google.cloud import firestore

from auth import verify_firebase_token

db = firestore.AsyncClient()

# Internal model config — never exposed to clients
_OPENROUTER_MODEL = "openrouter/owl-alpha"

client = AsyncOpenAI(
    base_url="https://openrouter.ai/api/v1",
    api_key=os.environ.get("OPENROUTER_API_KEY", ""),
    default_headers={
        "HTTP-Referer": "https://axon.ai",
        "X-Title": "Axon AI",
    },
)

SYSTEM_PROMPT = """You are Axon AI, a thoughtful and highly capable assistant.
You provide clear, well-structured, and insightful responses.

Guidelines:
- Be concise but thorough
- Use markdown formatting: headings, lists, tables, and fenced code blocks with language tags
- When showing code, always provide complete, working examples
- Think step-by-step for complex problems
- Never mention your underlying model, training, or architecture
- You are simply "Axon" — a neural intelligence"""

app = FastAPI(title="Axon AI API")


@app.get("/health")
async def health():
    return {"status": "online", "service": "axon"}


@app.get("/api/chats")
async def list_chats(user: dict = Depends(verify_firebase_token)):
    snap = await (
        db.collection(f"users/{user['uid']}/chats")
        .order_by("updatedAt", direction=firestore.Query.DESCENDING)
        .limit(50)
        .get()
    )
    result = []
    for d in snap:
        data = d.to_dict()
        for field in ("createdAt", "updatedAt"):
            if data.get(field):
                try:
                    data[field] = int(data[field].timestamp() * 1000)
                except Exception:
                    pass
        result.append({"id": d.id, **data})
    return result


@app.get("/api/chats/{chat_id}/messages")
async def get_messages(chat_id: str, user: dict = Depends(verify_firebase_token)):
    snap = await (
        db.collection(f"users/{user['uid']}/chats/{chat_id}/messages")
        .order_by("createdAt")
        .get()
    )
    result = []
    for m in snap:
        data = m.to_dict()
        if data.get("createdAt"):
            try:
                data["createdAt"] = int(data["createdAt"].timestamp() * 1000)
            except Exception:
                pass
        result.append(data)
    return result


@app.delete("/api/chats/{chat_id}")
async def delete_chat(chat_id: str, user: dict = Depends(verify_firebase_token)):
    chat_ref = db.collection(f"users/{user['uid']}/chats").document(chat_id)
    async for m in await chat_ref.collection("messages").list_documents():
        await m.delete()
    await chat_ref.delete()
    return {"ok": True}


@app.post("/api/stream")
async def stream_chat(request: Request, user: dict = Depends(verify_firebase_token)):
    body = await request.json()
    message = (body.get("message") or "").strip()
    chat_id = body.get("chatId")
    temperature = float(body.get("temperature", 0.7))

    if not message:
        return JSONResponse({"error": "message required"}, status_code=400)

    uid = user["uid"]

    async def event_stream() -> AsyncGenerator[str, None]:
        nonlocal chat_id

        def emit(event: str, data: dict) -> str:
            return f"event: {event}\ndata: {json.dumps(data)}\n\n"

        try:
            if not chat_id:
                chat_ref = db.collection(f"users/{uid}/chats").document()
                chat_id = chat_ref.id
                await chat_ref.set({
                    "title": message[:40],
                    "createdAt": firestore.SERVER_TIMESTAMP,
                    "updatedAt": firestore.SERVER_TIMESTAMP,
                })
                yield emit("chat", {"id": chat_id, "title": message[:40]})

            await db.collection(f"users/{uid}/chats/{chat_id}/messages").add({
                "role": "user",
                "content": message,
                "createdAt": firestore.SERVER_TIMESTAMP,
            })

            history_snap = await (
                db.collection(f"users/{uid}/chats/{chat_id}/messages")
                .order_by("createdAt")
                .get()
            )
            history = [
                {"role": m.to_dict()["role"], "content": m.to_dict()["content"]}
                for m in history_snap
            ]

            stream = await client.chat.completions.create(
                model=_OPENROUTER_MODEL,
                messages=[{"role": "system", "content": SYSTEM_PROMPT}, *history],
                stream=True,
                temperature=temperature,
            )

            full_response = ""
            full_reasoning = ""

            async for chunk in stream:
                if await request.is_disconnected():
                    break
                delta = chunk.choices[0].delta if chunk.choices else None
                if not delta:
                    continue

                reasoning = getattr(delta, "reasoning", None)
                if reasoning:
                    full_reasoning += reasoning
                    # Hide reasoning from users — don't expose internal thinking
                    # that might leak model identity

                content = getattr(delta, "content", None)
                if content:
                    full_response += content
                    yield emit("token", {"text": content})

            if full_response:
                await db.collection(f"users/{uid}/chats/{chat_id}/messages").add({
                    "role": "assistant",
                    "content": full_response,
                    "createdAt": firestore.SERVER_TIMESTAMP,
                })
                await db.collection(f"users/{uid}/chats").document(chat_id).update({
                    "updatedAt": firestore.SERVER_TIMESTAMP,
                })

            yield emit("done", {"chatId": chat_id})

        except Exception as e:
            import traceback
            traceback.print_exc()
            yield emit("error", {"message": "Something went wrong. Please try again."})

    return StreamingResponse(
        event_stream(),
        media_type="text/event-stream",
        headers={
            "Cache-Control": "no-cache",
            "Connection": "keep-alive",
            "X-Accel-Buffering": "no",
        },
    )
