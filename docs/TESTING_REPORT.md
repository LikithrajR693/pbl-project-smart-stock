# Testing report

Generated 2026-11-29T21:01:52.

## Test files found

- java: 0 file(s)
- python: 4 file(s)
- js: 0 file(s)

## Test execution

### ai-service: PASSED (exit 0)
Command: `python -m pytest -q` (2.3s)
```
.............                                                            [100%]
============================== warnings summary ===============================
..\..\..\..\..\..\..\AppData\Local\Programs\Python\Python313\Lib\site-packages\starlette\testclient.py:40
  C:\Users\LIKITH RAJ R\AppData\Local\Programs\Python\Python313\Lib\site-packages\starlette\testclient.py:40: DeprecationWarning: The anyio.abc.BlockingPortal alias is deprecated, use anyio.from_thread.BlockingPortal instead.
    _PortalFactoryType = typing.Callable[[], typing.ContextManager[anyio.abc.BlockingPortal]]

-- Docs: https://docs.pytest.org/en/stable/how-to/capture-warnings.html
13 passed, 1 warning in 1.41s
```

### backend: NOT RUN
Command: `mvn -q test` (0.0s)
```
NOT RUN: FileNotFoundError: [WinError 2] The system cannot find the file specified
```

Passing automated tests do not prove the features work end to end; see FEATURE_STATUS.md for manual checks.
