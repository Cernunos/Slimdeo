/* SPDX-License-Identifier: AGPL-3.0-only */

#include <windows.h>
#include <msi.h>
#include <msiquery.h>

/* Regional number and date formats can differ from the display language. */
__declspec(dllexport) UINT WINAPI DetectSlimdeoLanguage(MSIHANDLE installer)
{
    const LANGID language = GetUserDefaultUILanguage();
    const LPCWSTR locale = PRIMARYLANGID(language) == LANG_FRENCH ? L"fr" : L"en";
    return MsiSetPropertyW(installer, L"SLIMDEO_WIZARD_LANGUAGE", locale);
}
