/*
 * Copyright (c) 2013 L2jMobius
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be
 * included in all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 * WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR
 * IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */
package org.l2jmobius.gameserver.taskmanagers;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.network.serverpackets.ExShowScreenMessage;

/**
 * Task manager for party assist mode.
 * Continuously updates the target of players who are in "assist mode" to match their assist target's current target.
 * @author Custom Patch
 */
public class PartyAssistTaskManager implements Runnable
{
	private static final int UPDATE_INTERVAL = 500; // Update every 500ms
	private static final int MAX_DISTANCE = 2000; // Max distance to assist target

	private final Set<Player> _players = ConcurrentHashMap.newKeySet();
	private ScheduledFuture<?> _task = null;

	protected PartyAssistTaskManager()
	{
		// Singleton
	}

	/**
	 * Starts assist mode for a player.
	 * @param player the player
	 */
	public void startAssist(Player player)
	{
		if (player == null)
		{
			return;
		}

		_players.add(player);

		// Start task if not running
		if (_task == null)
		{
			_task = ThreadPool.scheduleAtFixedRate(this, UPDATE_INTERVAL, UPDATE_INTERVAL);
		}
	}

	/**
	 * Stops assist mode for a player.
	 * @param player the player
	 */
	public void stopAssist(Player player)
	{
		if (player == null)
		{
			return;
		}

		_players.remove(player);
		player.setPartyAssisting(false);
		player.setAssistTarget(null);

		// Clear the on-screen assist indicator
		player.sendPacket(new ExShowScreenMessage("Assist OFF", 3000));

		// Stop task if no players
		if (_players.isEmpty() && (_task != null))
		{
			_task.cancel(false);
			_task = null;
		}
	}

	@Override
	public void run()
	{
		for (Player player : _players)
		{
			try
			{
				processPlayer(player);
			}
			catch (Exception e)
			{
				e.printStackTrace();
			}
		}
	}

	private void processPlayer(Player player)
	{
		// Validation checks
		if ((player == null) || !player.isOnline() || player.isDead())
		{
			stopAssist(player);
			return;
		}

		if (!player.isPartyAssisting())
		{
			stopAssist(player);
			return;
		}

		final Player assistTarget = player.getAssistTarget();
		if ((assistTarget == null) || !assistTarget.isOnline() || assistTarget.isDead())
		{
			stopAssist(player);
			return;
		}

		// Check if still in same party
		final Party party = player.getParty();
		final Party assistTargetParty = assistTarget.getParty();
		if ((party == null) || (assistTargetParty == null) || (party != assistTargetParty))
		{
			stopAssist(player);
			return;
		}

		// Check distance
		if (player.calculateDistance3D(assistTarget) > MAX_DISTANCE)
		{
			// Too far, don't update target but don't stop assisting
			return;
		}

		// Update player's target to match assist target's target
		final WorldObject assistTargetTarget = assistTarget.getTarget();
		if ((assistTargetTarget != null) && assistTargetTarget.isTargetable())
		{
			// Only update if it's a different target
			if (player.getTarget() != assistTargetTarget)
			{
				player.setTarget(assistTargetTarget);
			}
		}

		// Update starting point to assist target's position (for return-to-start feature)
		if (player.getAutoPlaySettings().hasStartLocation())
		{
			player.getAutoPlaySettings().setStartLocation(new Location(assistTarget));
		}
	}

	public static PartyAssistTaskManager getInstance()
	{
		return SingletonHolder.INSTANCE;
	}

	private static class SingletonHolder
	{
		protected static final PartyAssistTaskManager INSTANCE = new PartyAssistTaskManager();
	}
}
