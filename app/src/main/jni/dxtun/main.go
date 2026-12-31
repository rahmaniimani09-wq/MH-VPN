// Build: go build -buildmode=c-shared -ldflags="-s -w" -o libdxtun.so .
package main

/*
#include <stdlib.h>
#include <stdint.h>
*/
import "C"

import (
	"fmt"
	"net/netip"
	"os"
	"runtime"
	"strconv"
	"strings"
	"sync"

	"github.com/UnboundTechCo/dxtun"
	"github.com/UnboundTechCo/dxtun/device"
)

var dxtunMu sync.Mutex
var activeTunnel *dxtun.Tunnel

//export StartTunnelFd
func StartTunnelFd(fd C.int, mtu C.int, proxyPort *C.char, resolverPort *C.char, dnsIp *C.char) C.int {
	dxtunMu.Lock()
	defer dxtunMu.Unlock()

	if activeTunnel != nil {
		return -1 // already running
	}

	device, err := device.Borrow(int(fd))
	if err != nil {
		fmt.Fprintf(os.Stderr, "dxtun: borrow device failed: %v\n", err)
		return -2
	}

	proxyStr := C.GoString(proxyPort)
	resolverStr := C.GoString(resolverPort)
	dnsStr := C.GoString(dnsIp)

	proxyAddr, err := netip.ParseAddrPort(fmt.Sprintf("127.0.0.1:%s", proxyStr))
	if err != nil {
		device.Close()
		return -3
	}
	resolverAddr, err := netip.ParseAddrPort(fmt.Sprintf("127.0.0.1:%s", resolverStr))
	if err != nil {
		device.Close()
		return -4
	}
	dnsAddr, err := netip.ParseAddr(dnsStr)
	if err != nil {
		device.Close()
		return -5
	}

	cfg := dxtun.Config{
		Device:    device,
		MTU:       int(mtu),
		Proxy:     proxyAddr,
		Resolver:  resolverAddr,
		DNS:       []netip.Addr{dnsAddr},
		Split:     dxtun.Split{Mode: 0}, // Off: everything through tunnel
		Prepare:   nil,                  // Android: kernel keeps core's sockets out
		Log: func(msg string) {
			fmt.Fprintf(os.Stderr, "dxtun: %s\n", msg)
		},
		Crashed: func(cause any, stack []byte) {
			fmt.Fprintf(os.Stderr, "dxtun crashed: %v\n%s", cause, stack)
		},
	}

	tunnel, err := dxtun.Start(cfg)
	if err != nil {
		device.Close()
		fmt.Fprintf(os.Stderr, "dxtun: start failed: %v\n", err)
		return -6
	}

	activeTunnel = tunnel
	return 0
}

//export StopTunnelFd
func StopTunnelFd() C.int {
	dxtunMu.Lock()
	defer dxtunMu.Unlock()

	if activeTunnel == nil {
		return 0
	}

	if err := activeTunnel.Close(); err != nil {
		fmt.Fprintf(os.Stderr, "dxtun: close failed: %v\n", err)
		activeTunnel = nil
		return -1
	}

	activeTunnel = nil
	return 0
}

//export DxtunIsAlive
func DxtunIsAlive() C.int {
	dxtunMu.Lock()
	defer dxtunMu.Unlock()
	if activeTunnel == nil {
		return 0
	}
	return 1
}

//export DxtunVersion
func DxtunVersion() *C.char {
	return C.CString("0.1.0")
}

//export DxtunSupportedAbis
func DxtunSupportedAbis() *C.char {
	abis := []string{"arm64-v8a", "armeabi-v7a"}
	if runtime.GOARCH == "arm" {
		abis = []string{"armeabi-v7a"}
	}
	return C.CString(strings.Join(abis, ","))
}

//export DxtunParsePort
func DxtunParsePort(s *C.char) C.int {
	port, err := strconv.Atoi(C.GoString(s))
	if err != nil {
		return -1
	}
	return C.int(port)
}

func main() {}