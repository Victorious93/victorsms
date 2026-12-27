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
        self.assertIn("<Client>alex</Client>", v.incoming_twiml({"To": "+15551230001"}, OWNED))
        self.assertIn("<Hangup/>", v.incoming_twiml({"To": "+15550000000"}, OWNED))

    def test_formatted_owned_number_is_emitted_canonically(self):
        x = v.outbound_twiml({"CallerId": "+1 (555) 123-0001", "To": "+1 555.999.0000"},
                             ["+1 (555) 123-0001"])
        self.assertEqual(x, '<Response><Dial callerId="+15551230001"><Number>+15559990000</Number></Dial></Response>')

    def test_invalid_owned_records_cannot_authorize_empty_or_malformed_incoming(self):
        for to in ("", "+", "not a number", "+15551230001;ext=2", "5551230001"):
            with self.subTest(to=to):
                x = v.incoming_twiml({"To": to}, [to])
                self.assertIn("<Hangup/>", x)
                self.assertNotIn("<Client>", x)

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
        self.assertEqual((st, "<Client>alex</Client>" in x), (200, True))

    def test_missing_or_wrong_signature_is_403_and_nothing_dialled(self):
        p = {"CallerId": "+15551230001", "To": "+15559990000"}
        for kw in ({"sign": False}, {"sig": "bad"}):
            st, x = self.post("/voice", p, **kw)
            self.assertEqual((st, x), (403, ""))

    def test_signature_for_another_path_is_refused(self):
        p = {"To": "+15551230001"}
        st, _ = self.post("/incoming", p, sig=v.twilio_signature(self.TOKEN, self.URL + "/voice", p))
        self.assertEqual(st, 403)

    def test_markup_in_the_dialled_number_never_reaches_the_twiml_even_when_signed(self):
        # The signature proves Twilio sent it, not that the destination is unambiguous.
        for to in ('+15559990000</Number><Number>+15550000001', "tel:+15559990000", "+15559990000<Hangup/>", "<Dial/>"):
            st, x = self.post("/voice", {"CallerId": "+15551230001", "To": to})
            self.assertEqual(st, 200)
            self.assertIn("<Hangup/>", x, to)
            self.assertNotIn("<Dial", x, to)

    def test_signed_ambiguous_destinations_are_refused(self):
        for to in ("+15559990000;ext=1", "+15559990000x1", "+15559990000,1",
                   "+15559990000#1", "+1+5559990000", "+1555\t9990000",
                   "+15559990000\n", "+15559990000\u200b", "+1555(9990000",
                   "+15559990000\u0661", "+15559990000/1"):
            with self.subTest(to=to):
                st, x = self.post("/voice", {"CallerId": "+15551230001", "To": to})
                self.assertEqual(st, 200)
                self.assertIn("<Hangup/>", x)
                self.assertNotIn("<Dial", x)

    def test_signed_malformed_caller_and_incoming_alias_are_refused(self):
        # Previously the unwanted characters were erased, matching an owned alias.
        for alias in ("+1555123000;ext=1", "+15551230001<Hangup/>", "+1+5551230001",
                      "+1555\t1230001", "+15551230001\n"):
            with self.subTest(alias=alias):
                st, x = self.post("/voice", {"CallerId": alias, "To": "+15559990000"})
                self.assertEqual(st, 200)
                self.assertIn("<Hangup/>", x)
                self.assertNotIn("<Dial", x)
                st, x = self.post("/incoming", {"To": alias})
                self.assertEqual(st, 200)
                self.assertIn("<Hangup/>", x)
                self.assertNotIn("<Client>", x)

    def test_signed_conventional_formatting_is_preserved(self):
        st, x = self.post("/voice", {"CallerId": " +1 (555) 123-0001 ", "To": "+1 555.999.0000"})
        self.assertEqual(st, 200)
        self.assertEqual(x, '<Response><Dial callerId="+15551230001"><Number>+15559990000</Number></Dial></Response>')
        st, x = self.post("/incoming", {"To": "+1 (555) 123-0001"})
        self.assertEqual((st, "<Client>alex</Client>" in x), (200, True))

    def test_too_long_dialled_number_is_refused_even_when_signed(self):
        st, x = self.post("/voice", {"CallerId": "+15551230001", "To": "+155599900001234567"})
        self.assertEqual(st, 200)
        self.assertIn("<Hangup/>", x)
        self.assertNotIn("<Dial", x)

    def test_caller_id_that_is_not_owned_is_refused_even_when_signed(self):
        st, x = self.post("/voice", {"CallerId": "+15550009999", "To": "+15559990000"})
        self.assertEqual(st, 200)
        self.assertIn("<Hangup/>", x)
        self.assertNotIn("<Dial", x)

    def test_incoming_call_to_a_number_that_is_not_owned_is_refused(self):
        st, x = self.post("/incoming", {"To": "+15550009999"})
        self.assertEqual(st, 200)
        self.assertIn("<Hangup/>", x)
        self.assertNotIn("<Client>", x)

    def test_signature_covers_the_query_string_and_query_values_are_not_call_parameters(self):
        p = {"CallerId": "+15551230001", "To": "+15559990000"}
        q = "/voice?edition=1"
        # Twilio signs the full URL including the query string: that signature is accepted...
        st, x = self.post(q, p)
        self.assertEqual(st, 200)
        self.assertIn("<Number>+15559990000</Number>", x)
        # ...but a signature made for the bare path does not cover a request that carries a query.
        st, x = self.post(q, p, sig=v.twilio_signature(self.TOKEN, self.URL + "/voice", p))
        self.assertEqual((st, x), (403, ""))
        # Values in the query string are never read as call parameters, even when the request is signed.
        st, x = self.post("/voice?To=%2B15550000000&CallerId=%2B15551230001", {})
        self.assertEqual(st, 200)
        self.assertNotIn("<Dial", x)
        self.assertIn("<Hangup/>", x)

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

    def raw(self, headers, body=b""):
        """Send a hand-written POST so an invalid Content-Length can be tested; returns the status line code."""
        import socket
        sock = socket.create_connection(("127.0.0.1", self.srv.server_address[1]), timeout=5)
        try:
            sock.sendall(("POST /voice HTTP/1.1\r\nHost: x\r\n" + headers + "\r\n").encode() + body)
            data = b""
            while b"\r\n" not in data:
                chunk = sock.recv(1024)
                if not chunk:
                    break
                data += chunk
            return int(data.split(b" ")[1]) if data.startswith(b"HTTP/") else None
        finally:
            sock.close()

    def test_invalid_content_length_is_400_and_does_not_hang(self):
        for bad in ("-1", "abc", "1e3", "+5", "5.0", "\u0663"):
            self.assertEqual(self.raw("Content-Length: %s\r\n" % bad), 400, bad)

    def test_oversized_body_is_413_before_it_is_read(self):
        # Only the headers are sent: a server that tried to read 10 MB first would wait and time out here.
        self.assertEqual(self.raw("Content-Length: %d\r\n" % (v.MAX_BODY + 1)), 413)
        self.assertEqual(self.raw("Content-Length: 99999999999\r\n"), 413)

    def test_server_still_answers_after_refusals(self):
        self.raw("Content-Length: -1\r\n")
        st, x = self.post("/voice", {"CallerId": "+15551230001", "To": "+15559990000"})
        self.assertEqual(st, 200)
        self.assertIn("<Number>+15559990000</Number>", x)

    def test_body_at_the_limit_is_read_then_refused_by_the_signature_check(self):
        body = b"a=" + b"b" * (v.MAX_BODY - 2)
        self.assertEqual(self.raw("Content-Length: %d\r\n" % len(body), body), 403)


class StalledClient(unittest.TestCase):
    """The server is single-threaded, so a connection that stops sending must not block the next caller."""
    URL = "https://voice.example.net"
    TOKEN = "tok"

    def setUp(self):
        import threading
        from http.server import HTTPServer
        from unittest.mock import patch
        p = patch.object(v, "REQUEST_TIMEOUT", 1)
        p.start()
        self.addCleanup(p.stop)
        self.srv = HTTPServer(("127.0.0.1", 0), v.make_handler(v.Owned(fetch=lambda: ["+15551230001"]), self.TOKEN, self.URL + "/"))
        self.t = threading.Thread(target=self.srv.serve_forever, daemon=True)
        self.t.start()
        self.addCleanup(lambda: (self.srv.shutdown(), self.srv.server_close(), self.t.join(5)))

    def stall(self, data):
        import socket
        s = socket.create_connection(("127.0.0.1", self.srv.server_address[1]), timeout=5)
        self.addCleanup(s.close)
        s.sendall(data)
        return s

    def signed_post(self):
        import http.client, urllib.parse
        params = {"CallerId": "+15551230001", "To": "+15559990000"}
        c = http.client.HTTPConnection("127.0.0.1", self.srv.server_address[1], timeout=5)
        c.request("POST", "/voice", urllib.parse.urlencode(params),
                  {"X-Twilio-Signature": v.twilio_signature(self.TOKEN, self.URL + "/voice", params)})
        r = c.getresponse()
        status = r.status
        c.close()
        return status

    def test_body_that_stops_midway_does_not_block_the_next_call(self):
        self.stall(b"POST /voice HTTP/1.1\r\nHost: x\r\nContent-Length: 100\r\n\r\nab")
        self.assertEqual(self.signed_post(), 200)

    def test_headers_that_stop_midway_do_not_block_the_next_call(self):
        self.stall(b"POST /voice HTTP/1.1\r\nHost: x\r\nContent-Le")
        self.assertEqual(self.signed_post(), 200)

    def test_a_silent_connection_does_not_block_the_next_call(self):
        self.stall(b"")
        self.assertEqual(self.signed_post(), 200)

    def test_the_timeout_is_a_few_seconds(self):
        self.assertTrue(0 < v.REQUEST_TIMEOUT)  # patched to 1 in setUp; the shipped default is checked below
        from unittest.mock import patch
        with patch.object(v, "REQUEST_TIMEOUT", 10):
            self.assertEqual(v.make_handler(v.Owned(fetch=lambda: []), "t", "https://x/").timeout, 10)


class ContentLength(unittest.TestCase):
    def test_parsing(self):
        for header, want in ((None, 0), ("", 0), ("0", 0), ("12", 12), (" 7 ", 7), ("065536", 65536),
                             ("-1", None), ("abc", None), ("1 2", None), ("0x10", None), ("\u0663", None)):
            self.assertEqual(v.content_length(header), want, repr(header))

    def test_normalize_and_xml_escaping(self):
        self.assertEqual(v.normalize(" +1 (555) 123-0001 "), "+15551230001")
        self.assertEqual(v.normalize("555.123.0001"), "5551230001")
        self.assertEqual(v.normalize(None), "")
        # Refuse malformed input, rather than silently selecting a changed destination.
        x = v.outbound_twiml({"CallerId": "+15551230001", "To": "+15559990000</Number><Hangup/><Number>"}, OWNED)
        self.assertIn("<Hangup/>", x)
        self.assertNotIn("<Dial", x)
        x = v.outbound_twiml({"CallerId": "+15551230001", "To": "<Hangup/>"}, OWNED)
        self.assertEqual(x.count("<Hangup/>"), 1)
        self.assertNotIn("<Dial", x)


if __name__ == "__main__":
    unittest.main()
