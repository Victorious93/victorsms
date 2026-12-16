import unittest
import voice_shim as v

OWNED = ["+15551230001"]


class T(unittest.TestCase):
    def test_outbound_owned(self):
        x = v.outbound_twiml({"CallerId": "+1 555 123 0001", "To": "+15559990000"}, OWNED)
        self.assertIn('callerId="+15551230001"', x); self.assertIn("<Number>+15559990000</Number>", x)

    def test_outbound_refuses_spoof(self):
        for p in ({"CallerId": "+15557770000", "To": "+15559990000"}, {"To": "+15559990000"},
                  {"CallerId": "+15551230001", "To": "<x>"}):
            self.assertIn("<Hangup/>", v.outbound_twiml(p, OWNED))
        self.assertIn("<Hangup/>", v.outbound_twiml({"CallerId": "+15551230001", "To": "+15559990000"}, []))

    def test_incoming(self):
        self.assertIn("<Client>don</Client>", v.incoming_twiml({"To": "+15551230001"}, OWNED))
        self.assertIn("<Hangup/>", v.incoming_twiml({"To": "+15550000000"}, OWNED))

    def test_signature(self):
        # Twilio scheme: base64(HMAC-SHA1(auth_token, url + concat(sorted key+value))).
        import base64, hashlib, hmac
        url = "https://voice.example.net/voice"
        p = {"To": "+15559990000", "CallerId": "+15551230001", "CallSid": "CA1"}
        expect = base64.b64encode(hmac.new(b"tok", (url + "CallSidCA1" + "CallerId+15551230001" + "To+15559990000").encode(), hashlib.sha1).digest()).decode()
        self.assertEqual(v.twilio_signature("tok", url, p), expect)
        self.assertTrue(v.valid_signature("tok", url, p, expect))
        self.assertFalse(v.valid_signature("tok", url, p, "bad"))
        self.assertFalse(v.valid_signature("", url, p, None))


class Cache(unittest.TestCase):
    def test_owned_is_cached_within_ttl_and_refetched_after(self):
        calls = []
        o = v.Owned(fetch=lambda: calls.append(1) or ["+15551230001"], ttl=60)
        o.get(); o.get()
        self.assertEqual(len(calls), 1)
        o.at -= 61
        o.get()
        self.assertEqual(len(calls), 2)

    def test_outbound_refuses_calling_the_caller_id_itself(self):
        self.assertIn("<Hangup/>", v.outbound_twiml({"CallerId": "+15551230001", "To": "+1 555 123 0001"}, OWNED))


class Http(unittest.TestCase):
    """Real HTTP server on a loopback ephemeral port: signature gate, routing, and fail-closed number lookup."""
    URL = "https://voice.example.net"
    TOKEN = "tok"

    def setUp(self):
        import threading
        from http.server import HTTPServer
        self.owned = v.Owned(fetch=lambda: ["+15551230001"])
        self.srv = HTTPServer(("127.0.0.1", 0), v.make_handler(self.owned, self.TOKEN, self.URL + "/"))
        self.t = threading.Thread(target=self.srv.serve_forever, daemon=True)
        self.t.start()

    def tearDown(self):
        self.srv.shutdown(); self.srv.server_close(); self.t.join(5)

    def post(self, path, params, sign=True, sig=None):
        import http.client, urllib.parse
        body = urllib.parse.urlencode(params)
        h = {"Content-Type": "application/x-www-form-urlencoded"}
        if sign:
            h["X-Twilio-Signature"] = sig or v.twilio_signature(self.TOKEN, self.URL + path, params)
        c = http.client.HTTPConnection("127.0.0.1", self.srv.server_address[1], timeout=5)
        c.request("POST", path, body, h)
        r = c.getresponse()
        out = (r.status, r.read().decode())
        c.close()
        return out

    def test_signed_outbound_gets_twiml(self):
        st, x = self.post("/voice", {"CallerId": "+15551230001", "To": "+15559990000"})
        self.assertEqual(st, 200)
        self.assertIn("<Number>+15559990000</Number>", x)

    def test_signed_incoming_rings_the_app(self):
        st, x = self.post("/incoming", {"To": "+15551230001"})
        self.assertEqual((st, "<Client>don</Client>" in x), (200, True))

    def test_missing_or_wrong_signature_is_403_and_nothing_dialled(self):
        p = {"CallerId": "+15551230001", "To": "+15559990000"}
        for kw in ({"sign": False}, {"sig": "bad"}):
            st, x = self.post("/voice", p, **kw)
            self.assertEqual((st, x), (403, ""))

    def test_signature_for_another_path_is_refused(self):
        p = {"To": "+15551230001"}
        st, _ = self.post("/incoming", p, sig=v.twilio_signature(self.TOKEN, self.URL + "/voice", p))
        self.assertEqual(st, 403)

    def test_unknown_path_is_404(self):
        self.assertEqual(self.post("/other", {"a": "b"})[0], 404)

    def test_number_lookup_failure_refuses_the_call(self):
        def boom():
            raise OSError("twilio down")
        self.owned.fetch, self.owned.at = boom, 0
        st, x = self.post("/voice", {"CallerId": "+15551230001", "To": "+15559990000"})
        self.assertEqual(st, 200)
        self.assertIn("<Hangup/>", x)
        self.assertNotIn("<Dial", x)


if __name__ == "__main__":
    unittest.main()
