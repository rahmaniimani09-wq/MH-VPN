// MH VPN — پل OpenVPN (TunnelBear) برای اندروید.
//
// این برنامه تونل OpenVPN را با کتابخانهٔ minivpn بالا می‌آورد و بسته‌های IP خام را
// بین یک سوکت محلی و سرور جابه‌جا می‌کند. سمت اندروید همان بسته‌ها را با رابط TUN
// رد و بدل می‌کند؛ پس به SOCKS یا پشتهٔ TCP در فضای کاربر نیازی نیست.
//
// قالب داده روی سوکت: دو بایت طول (big-endian) + خود بسته.
package main

import (
	"context"
	"encoding/binary"
	"errors"
	"flag"
	"fmt"
	"io"
	"net"
	"os"
	"os/signal"
	"syscall"
	"time"

	"github.com/ooni/minivpn/pkg/config"
	"github.com/ooni/minivpn/pkg/tunnel"
)

const maxPacket = 2048

type simpleDialer struct {
	d net.Dialer
}

func (s *simpleDialer) DialContext(ctx context.Context, network, endpoint string) (net.Conn, error) {
	return s.d.DialContext(ctx, network, endpoint)
}

func main() {
	configPath := flag.String("config", "", "path to the generated .ovpn file")
	listen := flag.String("listen", "127.0.0.1:0", "local bridge address")
	timeout := flag.Int("timeout", 45, "handshake timeout in seconds")
	flag.Parse()

	if *configPath == "" {
		fmt.Println("[error] missing -config")
		os.Exit(2)
	}

	ctx, cancel := context.WithTimeout(context.Background(), time.Duration(*timeout)*time.Second)
	defer cancel()

	vpncfg := config.NewConfig(config.WithConfigFile(*configPath))
	fmt.Printf("[status] handshaking with %s over %s\n", vpncfg.Remote().Endpoint, vpncfg.Remote().Protocol)

	core, err := tunnel.Start(ctx, &simpleDialer{}, vpncfg)
	if err != nil {
		fmt.Printf("[error] handshake failed: %v\n", err)
		os.Exit(1)
	}
	defer core.Close()

	fmt.Printf("[status] tunnel up local=%s remote=%s\n", core.LocalAddr(), core.RemoteAddr())

	ln, err := net.Listen("tcp", *listen)
	if err != nil {
		fmt.Printf("[error] cannot listen: %v\n", err)
		os.Exit(1)
	}
	fmt.Printf("[ready] %s\n", ln.Addr().String())

	sig := make(chan os.Signal, 1)
	signal.Notify(sig, syscall.SIGINT, syscall.SIGTERM)
	go func() {
		<-sig
		core.Close()
		os.Exit(0)
	}()

	conn, err := ln.Accept()
	if err != nil {
		fmt.Printf("[error] accept failed: %v\n", err)
		os.Exit(1)
	}
	ln.Close()
	fmt.Println("[status] bridge connected")

	done := make(chan error, 2)
	go func() { done <- pumpSocketToTunnel(conn, core) }()
	go func() { done <- pumpTunnelToSocket(conn, core) }()

	err = <-done
	fmt.Printf("[status] bridge closed: %v\n", err)
	conn.Close()
	core.Close()
}

// بسته‌های TUN را از سوکت می‌خواند و به تونل می‌دهد.
func pumpSocketToTunnel(conn net.Conn, core *tunnel.TUN) error {
	header := make([]byte, 2)
	buf := make([]byte, maxPacket)
	for {
		if _, err := io.ReadFull(conn, header); err != nil {
			return err
		}
		size := int(binary.BigEndian.Uint16(header))
		if size <= 0 || size > maxPacket {
			return errors.New("bad frame length from app")
		}
		if _, err := io.ReadFull(conn, buf[:size]); err != nil {
			return err
		}
		if _, err := core.Write(buf[:size]); err != nil {
			return err
		}
	}
}

// بسته‌های تونل را به سوکت تحویل می‌دهد.
func pumpTunnelToSocket(conn net.Conn, core *tunnel.TUN) error {
	buf := make([]byte, maxPacket)
	header := make([]byte, 2)
	for {
		n, err := core.Read(buf)
		if n > 0 {
			binary.BigEndian.PutUint16(header, uint16(n))
			if _, werr := conn.Write(append(header, buf[:n]...)); werr != nil {
				return werr
			}
		}
		if err != nil {
			return err
		}
	}
}
