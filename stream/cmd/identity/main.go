// Local trial server identity. The APK includes only the certificate.
package main

import (
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/pem"
	"math/big"
	"os"
	"time"
)

func check(err error) {
	if err != nil {
		panic(err)
	}
}
func write(path, kind string, b []byte) {
	f, err := os.OpenFile(path, os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0600)
	check(err)
	check(pem.Encode(f, &pem.Block{Type: kind, Bytes: b}))
	check(f.Close())
}
func main() {
	k, e := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	check(e)
	serial, e := rand.Int(rand.Reader, new(big.Int).Lsh(big.NewInt(1), 120))
	check(e)
	c := &x509.Certificate{SerialNumber: serial, Subject: pkix.Name{CommonName: "Nestling local trial"}, NotBefore: time.Now().Add(-24 * time.Hour), NotAfter: time.Now().AddDate(1, 0, 0), KeyUsage: x509.KeyUsageDigitalSignature, ExtKeyUsage: []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth}}
	cert, e := x509.CreateCertificate(rand.Reader, c, c, &k.PublicKey, k)
	check(e)
	key, e := x509.MarshalECPrivateKey(k)
	check(e)
	write("../private/server.key", "EC PRIVATE KEY", key)
	write("../private/server.pem", "CERTIFICATE", cert)
}
