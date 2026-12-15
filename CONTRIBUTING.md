# Contributing

## Setup

```bash
python -m venv venv
source venv/bin/activate
pip install -r requirements.txt
cp .env.example .env   # fill in your local values
uvicorn main:app --host 127.0.0.1 --port 8000 --proxy-headers
```

## Workflow

1. Create a branch for your change: `git checkout -b your-name/short-description`
2. Make and test your changes locally.
3. Commit with a clear message.
4. Push your branch and open a Pull Request.

## Notes

- Do **not** commit `.env`, `event.db`, `uploads/`, or any secrets.
- Keep `.env.example` updated when adding new environment variables.
