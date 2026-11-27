from __future__ import annotations

import hashlib
import json
import time
import urllib.error
import urllib.request


class ApiError(RuntimeError):
    pass


# 任务停下时的最后一个事件，数据是任务快照
TERMINAL_EVENTS = ("task_finished", "task_waiting_user", "task_cancelled")


class DocAgentClient:

    def __init__(self, base_url: str, timeout: float = 60.0):
        self.base_url = base_url.rstrip("/")
        self.timeout = timeout
        self.token = None
        self.user_id = None

    def _request(self, method, path, body=None, auth=True):
        headers = {"Content-Type": "application/json"}
        if auth and self.token:
            headers["Authorization"] = "Bearer " + self.token
        data = None
        if body is not None:
            data = json.dumps(body, ensure_ascii=False).encode("utf-8")
        request = urllib.request.Request(
            self.base_url + path, data=data, headers=headers, method=method)
        try:
            with urllib.request.urlopen(request, timeout=self.timeout) as response:
                payload = json.loads(response.read().decode("utf-8"))
        except urllib.error.HTTPError as error:
            detail = error.read().decode("utf-8", "replace")[:500]
            raise ApiError(f"{method} {path} -> HTTP {error.code}: {detail}") from None
        except urllib.error.URLError as error:
            raise ApiError(f"{method} {path} -> {error.reason}") from None
        if isinstance(payload, dict) and "code" in payload:
            if payload["code"] not in (200, 0, None):
                raise ApiError(
                    f"{method} {path} -> code {payload['code']}: {payload.get('message')}")
            return payload.get("data")
        return payload

    def ensure_login(self, username, password, email):
        try:
            self.login(username, password)
        except ApiError:
            digest = hashlib.md5(username.encode("utf-8")).hexdigest()
            phone = "13" + str(int(digest[:12], 16) % 10 ** 9).zfill(9)
            self._request("POST", "/api/users/register", {
                "username": username, "password": password,
                "email": email, "phone": phone}, auth=False)
            self.login(username, password)

    def login(self, username, password):
        data = self._request("POST", "/api/users/login",
                             {"username": username, "password": password}, auth=False)
        self.token = data["accessToken"]
        self.user_id = (data.get("user") or {}).get("id")
        return data

    def create_document(self, title, content):
        return self._request("POST", "/api/documents",
                             {"title": title, "content": content})

    def get_document(self, document_id):
        return self._request("GET", f"/api/documents/{document_id}")

    def delete_document(self, document_id):
        try:
            self._request("DELETE", f"/api/documents/{document_id}")
        except ApiError:
            pass

    def list_user_documents(self):
        data = self._request("GET", f"/api/documents/user/{self.user_id}")
        if isinstance(data, dict):
            for key in ("records", "list", "items", "content", "documents"):
                if isinstance(data.get(key), list):
                    return data[key]
            return []
        return data or []

    def _stream(self, path, body, timeout_seconds):
        """POST 一条消息，读它返回的进度流直到关闭，返回结束事件里的任务快照。"""
        headers = {"Content-Type": "application/json", "Accept": "text/event-stream",
                   "Authorization": "Bearer " + self.token}
        request = urllib.request.Request(
            self.base_url + path, data=json.dumps(body, ensure_ascii=False).encode("utf-8"),
            headers=headers, method="POST")
        deadline = time.monotonic() + timeout_seconds
        event, data = None, []
        try:
            # 单次读的超时只要盖过心跳间隔（15 秒）；整体用 deadline 限
            with urllib.request.urlopen(request, timeout=self.timeout) as response:
                for raw in response:
                    if time.monotonic() > deadline:
                        raise ApiError(f"POST {path} still running after {timeout_seconds}s")
                    line = raw.decode("utf-8").rstrip("\r\n")
                    if line.startswith("event:"):
                        event = line[6:].strip()
                    elif line.startswith("data:"):
                        data.append(line[5:].lstrip(" "))
                    elif line == "":
                        if event in TERMINAL_EVENTS:
                            return json.loads("\n".join(data))
                        event, data = None, []
        except urllib.error.HTTPError as error:
            detail = error.read().decode("utf-8", "replace")[:500]
            raise ApiError(f"POST {path} -> HTTP {error.code}: {detail}") from None
        except urllib.error.URLError as error:
            raise ApiError(f"POST {path} -> {error.reason}") from None
        raise ApiError(f"POST {path}: stream closed without an end event")

    def submit_task(self, goal, idempotency_key, timeout_seconds, document_id=None,
                    workspace="all", model=None, session_id=None):
        body = {"task": goal, "idempotencyKey": idempotency_key, "workspace": workspace}
        if document_id:
            body["documentId"] = document_id
        if model:
            body["model"] = model
        if session_id:
            body["sessionId"] = session_id
        return self._stream("/api/agent/tasks", body, timeout_seconds)

    def continue_task(self, task_id, idempotency_key, timeout_seconds,
                      user_inputs=None, approved_tool_call_ids=None):
        body = {"idempotencyKey": idempotency_key,
                "userInputs": user_inputs or {},
                "approvedToolCallIds": approved_tool_call_ids or []}
        return self._stream(f"/api/agent/tasks/{task_id}/continue", body, timeout_seconds)

    def reject_approvals(self, task_id):
        return self._request(
            "POST", f"/api/agent/tasks/{task_id}/approvals/cancel")

    def get_task(self, task_id):
        return self._request("GET", f"/api/agent/tasks/{task_id}")

    def delete_task(self, task_id):
        try:
            self._request("DELETE", f"/api/agent/tasks/{task_id}")
        except ApiError:
            pass

    def session_history(self, session_id):
        return self._request("GET", f"/api/agent/sessions/{session_id}/history")

    def list_memory(self):
        return self._request("GET", "/api/agent/memory") or []

    def delete_memory(self, name):
        try:
            self._request("DELETE", f"/api/agent/memory/{name}")
        except ApiError:
            pass
