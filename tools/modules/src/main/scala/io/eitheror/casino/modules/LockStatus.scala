package io.eitheror.casino.modules

/**
 * What a tenant runs against its version lock (spec 029 FR-010, research R6): each running service's image tag,
 * read from the control plane, is the version its module runs. One line per difference, and any line refuses
 * the status, so a check can gate on it.
 */
object LockStatus:

  /** An image's tag: what follows the last colon after the last slash; none when the image names no tag. */
  def tag(image: String): Option[String] =
    val name = image.substring(image.lastIndexOf('/') + 1)
    Option.when(name.contains(':'))(name.substring(name.lastIndexOf(':') + 1)).filter(_.nonEmpty)

  /**
   * A brand: per module the lock names, `differs` when a service of it runs at another version and `missing`
   * when none of its services runs; then per module the lock does not name whose services run, `unlocked`.
   * Which module a service is is the manifests' (`manifests`, the working tree's); `running` is each running
   * service's image by name.
   */
  def brand(lock: Lock, manifests: Vector[ModuleManifest], running: Map[String, String]): Vector[String] =
    def versions(m: ModuleManifest): Vector[String] =
      m.services.map(_.name).flatMap(running.get).flatMap(i => tag(i).orElse(Some(i))).distinct.sorted
    val locked = lock.modules.toVector.map { (name, version) =>
      val now = manifests.find(_.name == name).map(versions).getOrElse(Vector.empty)
      val off = now.filterNot(_ == version.text)
      if now.isEmpty then Some(s"missing $name: locked ${version.text}, not running")
      else Option.when(off.nonEmpty)(s"differs $name: running ${off.mkString(", ")}, locked ${version.text}")
    }
    val unlocked = manifests.filterNot(m => lock.modules.contains(m.name)).flatMap { m =>
      Option(versions(m)).filter(_.nonEmpty).map(v => s"unlocked ${m.name}: running ${v.mkString(", ")}")
    }
    locked.flatten ++ unlocked

  /** A shared project: each of its services against the lock's one version. */
  def shared(version: Lock.Version, services: Vector[String], running: Map[String, String]): Vector[String] =
    services.flatMap { s =>
      running.get(s) match
        case None => Some(s"missing $s: locked ${version.text}, not running")
        case Some(image) =>
          val now = tag(image).getOrElse(image)
          Option.when(now != version.text)(s"differs $s: running $now, locked ${version.text}")
    }
