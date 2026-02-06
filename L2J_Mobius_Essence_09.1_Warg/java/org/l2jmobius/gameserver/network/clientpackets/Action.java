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
package org.l2jmobius.gameserver.network.clientpackets;

import org.l2jmobius.gameserver.config.NpcConfig;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.effects.AbstractEffect;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.model.skill.AbnormalType;
import org.l2jmobius.gameserver.model.skill.BuffInfo;
import org.l2jmobius.gameserver.network.PacketLogger;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.serverpackets.ActionFailed;
import org.l2jmobius.gameserver.network.serverpackets.ExShowScreenMessage;
import org.l2jmobius.gameserver.taskmanagers.PartyAssistTaskManager;

public class Action extends ClientPacket
{
	private int _objectId;
	@SuppressWarnings("unused")
	private int _originX;
	@SuppressWarnings("unused")
	private int _originY;
	@SuppressWarnings("unused")
	private int _originZ;
	private int _actionId;
	
	@Override
	protected void readImpl()
	{
		_objectId = readInt(); // Target object Identifier
		_originX = readInt();
		_originY = readInt();
		_originZ = readInt();
		_actionId = readByte(); // Action identifier : 0-Simple click, 1-Shift click
	}
	
	@Override
	protected void runImpl()
	{
		if (!getClient().getFloodProtectors().canPerformPlayerAction())
		{
			return;
		}
		
		// Get the current Player of the player
		final Player player = getPlayer();
		if (player == null)
		{
			return;
		}
		
		if (player.inObserverMode())
		{
			player.sendPacket(SystemMessageId.YOU_CANNOT_USE_THIS_FUNCTION_IN_THE_SPECTATOR_MODE);
			player.sendPacket(ActionFailed.STATIC_PACKET);
			return;
		}
		
		final BuffInfo info = player.getEffectList().getFirstBuffInfoByAbnormalType(AbnormalType.BOT_PENALTY);
		if (info != null)
		{
			for (AbstractEffect effect : info.getEffects())
			{
				if (!effect.checkCondition(-4))
				{
					player.sendPacket(SystemMessageId.YOU_HAVE_BEEN_REPORTED_AS_AN_ILLEGAL_PROGRAM_USER_SO_YOUR_ACTIONS_HAVE_BEEN_RESTRICTED);
					player.sendPacket(ActionFailed.STATIC_PACKET);
					return;
				}
			}
		}
		
		final WorldObject obj;
		if (player.getTargetId() == _objectId)
		{
			obj = player.getTarget();
		}
		else if (player.isInAirShip() && (player.getAirShip().getHelmObjectId() == _objectId))
		{
			obj = player.getAirShip();
		}
		else
		{
			obj = World.getInstance().findObject(_objectId);
		}
		
		// If object requested does not exist, add warn msg into logs
		if (obj == null)
		{
			// pressing e.g. pickup many times quickly would get you here
			player.sendPacket(ActionFailed.STATIC_PACKET);
			return;
		}
		
		if ((!obj.isTargetable() || player.isTargetingDisabled()) && !player.isGM())
		{
			player.sendPacket(ActionFailed.STATIC_PACKET);
			return;
		}
		
		// Players can't interact with objects in the other instances
		if (obj.getInstanceWorld() != player.getInstanceWorld())
		{
			player.sendPacket(ActionFailed.STATIC_PACKET);
			return;
		}
		
		// Only GMs can directly interact with invisible characters
		if (!obj.isVisibleFor(player))
		{
			player.sendPacket(ActionFailed.STATIC_PACKET);
			return;
		}
		
		// Check if the target is valid, if the player haven't a shop or isn't the requester of a transaction (ex : FriendInvite, JoinAlly, JoinParty...)
		if (player.getActiveRequester() != null)
		{
			// Actions prohibited when in trade
			player.sendPacket(ActionFailed.STATIC_PACKET);
			return;
		}
		
		player.onActionRequest();

		// PARTY ASSIST TOGGLE LOGIC - Double-click on party member within 1.5s to toggle assist mode
		if ((_actionId == 0) && (obj instanceof Player))
		{
			final Player clickedPlayer = (Player) obj;
			final Party party = player.getParty();

			// Check if clicked player is in the same party (excluding self)
			if ((party != null) && (clickedPlayer != player) && party.getMembers().contains(clickedPlayer))
			{
				// Check if this is a double-click (same member within 1.5 seconds)
				final boolean isDoubleClick = player.isDoubleClickOnPartyMember(clickedPlayer, 1500);

				if (isDoubleClick)
				{
					// Check cooldown to prevent rapid toggling
					if (!player.canTogglePartyAssist(1000))
					{
						player.clearPartyMemberClick();
						return;
					}

					final Player currentAssistTarget = player.getAssistTarget();

					// Check if already assisting this player -> TOGGLE OFF
					if (player.isPartyAssisting() && (currentAssistTarget == clickedPlayer))
					{
						// Already assisting this player -> TOGGLE OFF
						player.setPartyAssisting(false);
						player.setAssistTarget(null);
						PartyAssistTaskManager.getInstance().stopAssist(player);
						player.sendMessage("Party assist mode disabled.");

						// Clear the on-screen assist indicator
						player.sendPacket(new ExShowScreenMessage("Assist OFF", 3000));
						player.clearPartyMemberClick();
						return;
					}
					else
					{
						// Not assisting OR assisting different player -> TOGGLE ON / SWITCH
						if (player.isPartyAssisting() && (currentAssistTarget != null))
						{
							player.sendMessage("Switching assist from " + currentAssistTarget.getName() + " to " + clickedPlayer.getName());
						}

						// Enable assist mode for clicked player
						player.setPartyAssisting(true);
						player.setAssistTarget(clickedPlayer);
						PartyAssistTaskManager.getInstance().startAssist(player);
						player.sendMessage("Now assisting: " + clickedPlayer.getName());

						// Display on-screen assist indicator (5 minutes)
						player.sendPacket(new ExShowScreenMessage("Assisting: " + clickedPlayer.getName(), 300000));
						player.clearPartyMemberClick();
						return;
					}
				}
				else
				{
					// First click - record it and let normal action proceed
					player.recordPartyMemberClick(clickedPlayer);
				}
			}

			// RETURN-TO-START TOGGLE LOGIC - Double-click on self within 1.5s to toggle
			if (clickedPlayer == player)
			{
				final boolean isDoubleClick = player.isDoubleClickOnSelf(1500);

				if (isDoubleClick)
				{
					// Toggle return-to-start preference
					final boolean newState = player.getAutoPlaySettings().toggleReturnToStartEnabled();

					// When toggling ON, set current position as starting point
					if (newState)
					{
						final Location startLoc = new Location(player);
						player.getAutoPlaySettings().setStartLocation(startLoc);
						player.sendPacket(new ExShowScreenMessage("Return to Start: ON", 2000));
					}
					else
					{
						player.sendPacket(new ExShowScreenMessage("Return to Start: OFF", 2000));
					}

					player.clearSelfClick();
					return;
				}
				else
				{
					// First click - record it and let normal action proceed
					player.recordSelfClick();
				}
			}
		}

		switch (_actionId)
		{
			case 0:
			{
				obj.onAction(player);
				break;
			}
			case 1:
			{
				if (!player.isGM() && (!(obj.isNpc() && NpcConfig.ALT_GAME_VIEWNPC) || obj.isFakePlayer()))
				{
					obj.onAction(player, false);
				}
				else
				{
					obj.onActionShift(player);
				}
				break;
			}
			default:
			{
				// Invalid action detected (probably client cheating), log this
				PacketLogger.warning(getClass().getSimpleName() + ": Character: " + player.getName() + " requested invalid action: " + _actionId);
				player.sendPacket(ActionFailed.STATIC_PACKET);
				break;
			}
		}
	}
}
