// SPDX-License-Identifier: GPL-3.0-or-later
// CompetingWorlds.exe: runs the launcher with the Python in app\python. With a .py file as its first argument it
// runs that instead, which is how the launcher starts build.py.
#define PY_SSIZE_T_CLEAN
#include <Python.h>
#include <windows.h>

static wchar_t root[32768];

static const wchar_t* in_root(const wchar_t* rest)
{
    static wchar_t path[33024];
    swprintf(path, 33024, L"%ls\\%ls", root, rest);
    return path;
}

static int complain(const wchar_t* text)
{
    MessageBoxW(NULL, text, L"Competing Worlds", MB_ICONERROR);
    return 1;
}

int WINAPI wWinMain(HINSTANCE instance, HINSTANCE before, PWSTR line, int show)
{
    (void)instance, (void)before, (void)line, (void)show;
    if (!GetModuleFileNameW(NULL, root, 32768))
        return 1;
    *wcsrchr(root, L'\\') = 0;
    const size_t length = __argc > 1 ? wcslen(__wargv[1]) : 0;
    const int script = length > 3 && !_wcsicmp(__wargv[1] + length - 3, L".py");
    if (GetFileAttributesW(in_root(L"app\\launcher.py")) == INVALID_FILE_ATTRIBUTES)
        return complain(L"The app folder is missing. Unpack the whole zip file, then start the program from there.");

    PyPreConfig early;
    PyPreConfig_InitIsolatedConfig(&early);
    early.utf8_mode = 1;
    PyStatus status = Py_PreInitialize(&early);
    PyConfig config;
    PyConfig_InitIsolatedConfig(&config);
    config.buffered_stdio = 0;
    config.write_bytecode = 0;
    config.parse_argv = 0;
    config.module_search_paths_set = 1;
#define STEP(call) if (!PyStatus_Exception(status)) status = call
    STEP(PyConfig_SetString(&config, &config.home, in_root(L"app\\python")));
    STEP(PyConfig_SetString(&config, &config.program_name, __wargv[0]));
    STEP(PyConfig_SetString(&config, &config.executable, in_root(L"CompetingWorlds.exe")));
    STEP(PyWideStringList_Append(&config.module_search_paths, in_root(L"app\\python\\Lib")));
    STEP(PyWideStringList_Append(&config.module_search_paths, in_root(L"app\\python\\DLLs")));
    STEP(PyConfig_SetString(&config, &config.run_filename, script ? __wargv[1] : in_root(L"app\\launcher.py")));
    if (!script)
        STEP(PyWideStringList_Append(&config.argv, in_root(L"app\\launcher.py")));
    for (int i = 1; i < __argc; i++)
        STEP(PyWideStringList_Append(&config.argv, __wargv[i]));
    STEP(Py_InitializeFromConfig(&config));
    PyConfig_Clear(&config);
    if (PyStatus_Exception(status))
        return script ? 1 : complain(L"The program could not start. Unpack the zip file again, then try once more.");
    const int result = Py_RunMain();
    if (result && !script)
        return complain(L"The launcher stopped because of a problem.");
    return result;
}
