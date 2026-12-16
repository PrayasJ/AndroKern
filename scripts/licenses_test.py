#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
import os, sys, unittest
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import licenses as L

class Policy(unittest.TestCase):
    def test_compatible(self):
        for e in ["MIT", "MIT OR Apache-2.0", "MIT/Apache-2.0", "Apache-2.0 WITH LLVM-exception OR MIT", "(MIT OR Apache-2.0) AND Unicode-3.0", "GPL-2.0-or-later", "LGPL-3.0-or-later"]:
            self.assertEqual(L.evaluate(e), (True, set()), e)
    def test_incompatible(self):
        for e in ["GPL-2.0-only", "MIT AND GPL-2.0-only", "AGPL-3.0-only", "SSPL-1.0"]:
            self.assertFalse(L.evaluate(e)[0], e)
        self.assertTrue(L.evaluate("GPL-2.0-only OR MIT")[0])
    def test_unknown(self):
        ok, unk = L.evaluate("Frobnicate-1.0 OR MIT")
        self.assertEqual(unk, {"Frobnicate-1.0"})
    def test_pom_names(self):
        self.assertEqual(L.spdx_from_pom([("The Apache Software License, Version 2.0", "http://www.apache.org/licenses/LICENSE-2.0.txt")]), "Apache-2.0")
        self.assertTrue(L.spdx_from_pom([("Weird Corp EULA", "")]).startswith("UNKNOWN"))
        self.assertEqual(L.spdx_from_pom([]), "NONE")
    def test_every_used_license_has_a_text_or_is_generic(self):
        for lid in ["MIT", "Apache-2.0", "BSD-3-Clause", "ISC", "Zlib", "OFL-1.1", "GPL-2.0-or-later", "LGPL-3.0-or-later"]:
            for f in L.TEXTS[lid]: self.assertTrue(os.path.isfile(os.path.join(L.ROOT, f)), f)

if __name__ == "__main__": unittest.main()
