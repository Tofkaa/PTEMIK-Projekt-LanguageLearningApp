# Keep the official connector binary, with the same patched Alpine runtime policy as the app.
FROM cloudflare/cloudflared@sha256:1984c699f48667554b8249e4f4953bf3d217ec20a9f6974a3770fb79712087e4 AS connector
FROM alpine:3.24@sha256:f59abe656b692d901e184be3445e084786602108599d2a51d229c0f5a48c71bf
RUN apk upgrade --no-cache && apk add --no-cache 'busybox>=1.37.0-r35' ca-certificates
COPY --from=connector /usr/local/bin/cloudflared /usr/local/bin/cloudflared
USER 65532:65532
RUN cloudflared version && cloudflared tunnel run --help | grep -q -- '--token-file'
ENTRYPOINT ["/usr/local/bin/cloudflared"]
