"""Firebase Auth verification for FastAPI."""
import os
from fastapi import Request, HTTPException
from firebase_admin import auth, credentials, initialize_app
from firebase_admin.exceptions import FirebaseError

if not os.environ.get("FIREBASE_INITIALIZED"):
    cred_path = os.environ.get("GOOGLE_APPLICATION_CREDENTIALS")
    try:
        cred = credentials.Certificate(cred_path) if cred_path else credentials.ApplicationDefault()
        initialize_app(cred)
    except ValueError:
        pass
    os.environ["FIREBASE_INITIALIZED"] = "1"


async def verify_firebase_token(request: Request) -> dict:
    auth_header = request.headers.get("authorization", "")
    if not auth_header.startswith("Bearer "):
        raise HTTPException(status_code=401, detail="Missing Authorization header")
    try:
        decoded = auth.verify_id_token(auth_header[7:])
        return {"uid": decoded["uid"], "email": decoded.get("email"), "name": decoded.get("name")}
    except FirebaseError as e:
        raise HTTPException(status_code=401, detail=f"Invalid token: {e}")
    except Exception as e:
        raise HTTPException(status_code=401, detail=f"Auth error: {e}")
