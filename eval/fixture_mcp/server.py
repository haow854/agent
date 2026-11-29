from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

# 和 Tavily MCP 同名同参，后端不用区分连的是哪一个
SEARCH_TOOL = {
    "name": "tavily_search",
    "description": "Web search (fixture).",
    "inputSchema": {
        "type": "object",
        "properties": {
            "query": {"type": "string"},
            "max_results": {"type": "number"},
        },
        "required": ["query"],
    },
}

EXTRACT_TOOL = {
    "name": "tavily_extract",
    "description": "Extract page content (fixture).",
    "inputSchema": {
        "type": "object",
        "properties": {
            "urls": {"type": "array", "items": {"type": "string"}},
        },
        "required": ["urls"],
    },
}


def load_fixtures(path):
    return json.loads(Path(path).read_text(encoding="utf-8"))


def search_result(fixtures, arguments):
    query = arguments.get("query") or ""
    for entry in fixtures.get("search", []):
        if all(keyword in query for keyword in entry["match"]):
            return entry["result"]
    return fixtures.get("searchDefault", "没有找到相关结果。")


# 按 Tavily 的格式返回整页正文，分段由后端的 web_fetch 自己做
def extract_result(fixtures, arguments):
    pages = [{"url": url, "raw_content": fixtures["fetch"].get(url, fixtures["fetchDefault"])}
             for url in arguments.get("urls") or []]
    return json.dumps({"results": pages, "failed_results": []}, ensure_ascii=False)


def handle(fixtures, message):
    method = message.get("method")
    if method == "initialize":
        version = (message.get("params") or {}).get("protocolVersion", "2024-11-05")
        return {
            "protocolVersion": version,
            "capabilities": {"tools": {}},
            "serverInfo": {"name": "docagent-eval-fixture", "version": "1.0.0"},
        }
    if method == "tools/list":
        return {"tools": [SEARCH_TOOL, EXTRACT_TOOL]}
    if method == "tools/call":
        params = message.get("params") or {}
        name = params.get("name")
        arguments = params.get("arguments") or {}
        if name == "tavily_search":
            text = search_result(fixtures, arguments)
        elif name == "tavily_extract":
            text = extract_result(fixtures, arguments)
        else:
            return {"content": [{"type": "text", "text": f"unknown tool {name}"}],
                    "isError": True}
        return {"content": [{"type": "text", "text": text}], "isError": False}
    if method == "ping":
        return {}
    return None


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--fixtures",
                        default=str(Path(__file__).with_name("fixtures.json")))
    args = parser.parse_args()
    fixtures = load_fixtures(args.fixtures)

    stdin = sys.stdin
    stdout = sys.stdout
    if hasattr(stdin, "reconfigure"):
        stdin.reconfigure(encoding="utf-8", errors="replace")
        stdout.reconfigure(encoding="utf-8")

    for line in stdin:
        line = line.strip()
        if not line:
            continue
        try:
            message = json.loads(line)
        except json.JSONDecodeError:
            continue
        if "id" not in message:
            continue
        result = handle(fixtures, message)
        if result is None:
            response = {"jsonrpc": "2.0", "id": message["id"],
                        "error": {"code": -32601,
                                  "message": f"method not found: {message.get('method')}"}}
        else:
            response = {"jsonrpc": "2.0", "id": message["id"], "result": result}
        stdout.write(json.dumps(response, ensure_ascii=False) + "\n")
        stdout.flush()


if __name__ == "__main__":
    main()
