# Ikala-Networking

Carries a game's messages between players and servers, and proves who each one is. It knows no game's messages: a game
gives it a codec that turns them into bytes and back, and handles what arrives.

## Connections

Both kinds are a `Connection`, so a game plays the same over either.

- **`LocalConnection`** hands the message object straight to the other end in the same process, with no codec and no
  copying. `SimulatedLink` can wrap it to act like a bad network, set by `-Dikala.net.delay` and `-Dikala.net.jitter` in
  milliseconds and `-Dikala.net.loss` as a share.
- **`UdpServer` and `UdpClient`** make a `UdpConnection` for each player, to other computers.

```java
UdpServer<Message> server = new UdpServer<>(address, MyCodec::new,
        connection -> message -> handle(connection, message),   // called on the network thread
        connection -> left(connection), PacketEndpoint.Settings.DEFAULT, 0);

UdpClient.connect(address, new MyCodec(), this::handle, this::closed, PacketEndpoint.Settings.DEFAULT, 0)
        .thenAccept(connection -> connection.send(hello));
```

Every end of a connection needs a `MessageCodec` of its own, so that a codec can remember what it sent and write only what
changed since. It also says which messages must arrive. Those arrive whole and in order. The rest may be lost or arrive
out of order, and have to fit one packet. `Compression` makes large messages smaller for codecs that want it.

## Signing in

The `auth` package has what players and servers need to prove who they are, with no central service.

- **`Identity`** is a player's one secret. Each server sees a different key made from it, so servers can't compare players.
- **`HostIdentity`** is a save's server id and key. **`KnownHosts`** remembers the key of each server a player has joined.
- **`ClientSignIn` and `ServerSignIn`** are the two ends of signing in, one of each for every connection.
- **`SignInProof`** is what each side signs. It covers both sides' random numbers, so a signature is good for one connection.

```java
// The player                                               // The server
var client = new ClientSignIn(GAME, identity, hosts, name);
send(client.nonce());                                      var server = new ServerSignIn(GAME, host, nonce);
                                                           send(server.proof());
send(client.answer(hostProof));                            byte[] key = server.verify(playerProof);
```

What they send is text, ready to go in a game's own messages. Either end throws a `SignInException` if the other doesn't
prove who it is, and the game puts the reason into words. The key `verify` returns is what tells a player apart from all
others. Their name is only what they ask to be called.

A game gives its `GameName`, which goes into its keys, files and signatures. **It can never change once anyone has played,**
or every player loses their accounts. Accounts, who may join, and the messages that carry the proofs are up to each game.

## Netty

Netty runs the sockets. No other plugin needs it, or has to list it.
